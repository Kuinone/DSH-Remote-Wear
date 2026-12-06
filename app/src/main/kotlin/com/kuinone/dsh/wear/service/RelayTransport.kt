package com.kuinone.dsh.wear.service

import com.kuinone.dsh.protocol.Codec
import com.kuinone.dsh.protocol.ControlFrame
import com.kuinone.dsh.protocol.FragmentCodec
import com.kuinone.dsh.protocol.NoiseIkHandshake
import com.kuinone.dsh.protocol.RelayFrames
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import java.util.concurrent.atomic.AtomicLong

/**
 * Relay transport: one WebSocket carrying JSON control frames.
 *
 * Handshake mirrors `packages/webrtc/src/index.ts` RelayTransport plus
 * `packages/plugin/src/client-secure-transport.ts`:
 *   hello -> hello.ack -> connect.request -> connect.accepted(connectionId)
 *   -> secure.handshake(step 1, m1) -> secure.handshake(step 2, m2) -> data
 * Data frames: `relay` control frame with base64url ciphertext, where the plaintext is
 * one SecureMessageCodec fragment (header + up to 48 KiB payload).
 */
class RelayTransport(
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
    private val url: String,
    private val deviceId: String,
    private val accessToken: String,
    private val targetDeviceId: String,
    private val localPrivateKey: ByteArray,
    private val localPublicKey: ByteArray,
    private val hostPublicKey: ByteArray,
) {
    enum class Phase { Idle, Connecting, Handshaking, Ready, Closed }

    private val _phase = MutableStateFlow(Phase.Idle)
    val phase: StateFlow<Phase> = _phase
    private val _failure = MutableStateFlow<String?>(null)
    val failure: StateFlow<String?> = _failure

    private val inbound = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
    /** Decrypted, reassembled `RemoteMessage` envelopes. */
    val messages: SharedFlow<ByteArray> = inbound

    private val outbound = Channel<ByteArray>(capacity = 64)

    companion object {
        private const val TAG = "DshRelay"
        private const val HANDSHAKE_TIMEOUT_MS = 20_000L
    }

    private val ready = CompletableDeferred<Unit>()

    private var socket: WebSocket? = null
    private var noise: NoiseIkHandshake? = null
    private var sendCipher: NoiseIkHandshake.TransportCipher? = null
    private var receiveCipher: NoiseIkHandshake.TransportCipher? = null
    private var connectionId: String? = null
    private val fragmentsOut = FragmentCodec()
    private val fragmentsIn = FragmentCodec()
    private val counter = AtomicLong(0)
    private var sizedCapabilitiesSent = false
    private var lastClose: String = "未收到服务器的 hello.ack"

    /**
     * Wall clock of the last frame the server sent on this socket.
     *
     * The server pings every `heartbeatIntervalMs` (25 s by default). Silence for well over two
     * heartbeats therefore means the link is gone even when TCP has not noticed yet — a half-open
     * socket that would otherwise keep the UI pinned at "connected" until the user acts.
     */
    @Volatile
    private var lastInboundAt: Long = 0L

    @Volatile
    private var heartbeatMs: Long = 25_000L

    @Volatile
    var alive: Boolean = false
        private set


    fun connectAsync() {
        _phase.value = Phase.Connecting
        lastInboundAt = System.currentTimeMillis()
        val request = Request.Builder().url(url).build()
        socket = client.newWebSocket(request, Listener())
        scope.launch { pumpOutbound() }
        scope.launch { watchdog() }
    }

    /** Declares the socket dead when the server has been silent for longer than any heartbeat gap. */
    private suspend fun watchdog() {
        while (_phase.value != Phase.Closed) {
            kotlinx.coroutines.delay(10_000)
            if (_phase.value != Phase.Ready) continue
            val silence = System.currentTimeMillis() - lastInboundAt
            if (silence > (heartbeatMs * 3).coerceAtLeast(75_000L)) {
                Log.w(TAG, "no frame for $silence ms, treating the relay socket as dead")
                fail("连接已失效：${silence / 1000} 秒没有收到服务器心跳")
                socket?.close(1001, "heartbeat timeout")
                return
            }
        }
    }

    /**
     * Waits for `hello.ack` + `connect.accepted` + Noise completion.
     *
     * `ready` is also cancelled by [fail] and [close], and an un-mapped cancellation surfaced as the
     * useless text "Job was cancelled"; report the recorded close reason (or a timeout) instead.
     */
    suspend fun awaitReady(): Result<Unit> = try {
        withTimeout(HANDSHAKE_TIMEOUT_MS) { ready.await() }
        Result.success(Unit)
    } catch (timeout: TimeoutCancellationException) {
        Result.failure(IllegalStateException(_failure.value ?: "连接超时：服务器没有回应 hello（${lastClose}）"))
    } catch (cancelled: CancellationException) {
        Result.failure(IllegalStateException(_failure.value ?: "连接被关闭（${lastClose}）"))
    } catch (error: Throwable) {
        Result.failure(IllegalStateException(_failure.value ?: error.message ?: "连接失败"))
    }

    fun send(message: ByteArray) {
        outbound.trySend(message)
    }

    fun close() {
        alive = false
        _phase.value = Phase.Closed
        ready.cancel()
        socket?.close(1000, "client closed")
        socket = null
        noise?.destroy()
        noise = null
        outbound.close()
    }

    private suspend fun pumpOutbound() {
        for (message in outbound) {
            val cipher = sendCipher ?: continue
            val socket = socket ?: continue
            runCatching {
                for (fragment in fragmentsOut.encode(message)) {
                    val ciphertext = cipher.encrypt(fragment)
                    val id = connectionId ?: error("relay connection is not authorized")
                    socket.send(
                        RelayFrames.encode(
                            "relay",
                            RelayFrames.relayPayload(id, targetDeviceId, counter.getAndIncrement(), Codec.b64u(ciphertext)),
                        ),
                    )
                }
            }
        }
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(
                RelayFrames.encode(
                    "hello",
                    buildJsonObject {
                        put("role", "client")
                        put("deviceId", deviceId)
                        put("accessToken", accessToken)
                        put("protocols", buildJsonArray { add(RelayFrames.PROTOCOL_VERSION) })
                        put("capabilities", buildJsonArray { add("transport.relay") })
                    },
                ),
            )
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            lastInboundAt = System.currentTimeMillis()
            val frame = runCatching { RelayFrames.decode(text) }.getOrElse { error ->
                fail("malformed relay frame: ${error.message}")
                return
            }
            handle(frame)
        }

        override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
            fail("relay control frames must be text JSON")
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            alive = false
            recordClose(code, reason)
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            alive = false
            recordClose(code, reason)
            _phase.value = Phase.Closed
            ready.cancel()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val status = response?.code
            val detail = t.message ?: "relay connection failed"
            fail(if (status != null && status != 101) "WebSocket 握手失败（HTTP $status）" else detail)
        }
    }

    private fun handle(frame: ControlFrame) {
        when (frame.type) {
            "hello.ack" -> {
                payloadString(frame.payload, "heartbeatIntervalMs")?.toLongOrNull()
                    ?.takeIf { it in 5_000L..600_000L }
                    ?.let { heartbeatMs = it }
                val protocol = payloadString(frame.payload, "protocol")?.toIntOrNull()
                if (protocol != null && protocol != RelayFrames.PROTOCOL_VERSION) {
                    fail("server selected an unsupported protocol version")
                    return
                }
                socket?.send(
                    RelayFrames.encode(
                        "connect.request",
                        buildJsonObject {
                            put("hostDeviceId", targetDeviceId)
                            put("preferredTransports", buildJsonArray { add("relay") })
                        },
                    ),
                )
            }

            "connect.accepted" -> {
                val id = payloadString(frame.payload, "connectionId")
                if (id.isNullOrEmpty()) {
                    fail("connect.accepted did not include a connectionId")
                    return
                }
                connectionId = id
                // The Host applies the transport hint before it creates the authenticated channel.
                socket?.send(
                    RelayFrames.encode(
                        "transport.selected",
                        buildJsonObject {
                            put("connectionId", id)
                            put("targetDeviceId", targetDeviceId)
                            put("transport", "relay")
                        },
                    ),
                )
                _phase.value = Phase.Handshaking
                val session = NoiseIkHandshake(
                    initiator = true,
                    localPrivateKey = localPrivateKey,
                    localPublicKey = localPublicKey,
                    remotePublicKey = hostPublicKey,
                    prologue = NoiseIkHandshake.prologue(id, targetDeviceId, deviceId),
                )
                noise = session
                val message1 = session.writeMessage(ByteArray(0))
                socket?.send(
                    RelayFrames.encode(
                        "secure.handshake",
                        RelayFrames.handshakePayload(id, targetDeviceId, 1, Codec.b64u(message1)),
                    ),
                )
            }

            "secure.handshake" -> {
                val step = payloadString(frame.payload, "step")?.toIntOrNull()
                val data = payloadString(frame.payload, "data")
                val session = noise
                if (step != 2 || data == null || session == null) {
                    fail("out-of-order Noise handshake message")
                    return
                }
                runCatching { session.readMessage(Codec.b64uDecode(data, "data")) }
                    .onSuccess {
                        val ciphers = session.split()
                        sendCipher = ciphers.send
                        receiveCipher = ciphers.receive
                        _phase.value = Phase.Ready
                        alive = true
                        lastInboundAt = System.currentTimeMillis()
                        ready.complete(Unit)
                    }
                    .onFailure { fail("Noise handshake failed: ${it.message}") }
            }

            "relay" -> {
                val payload = frame.payload
                val id = payloadString(payload, "connectionId")
                val ciphertext = payloadString(payload, "ciphertext")
                val cipher = receiveCipher
                if (id != connectionId || ciphertext == null || cipher == null) {
                    fail("received a relay frame for an unknown connection")
                    return
                }
                val frameBytes = runCatching { cipher.decrypt(Codec.b64uDecode(ciphertext, "ciphertext")) }
                    .getOrElse {
                        fail("authenticated channel rejected a frame")
                        return
                    }
                val message = fragmentsIn.decode(frameBytes) ?: return
                scope.launch { inbound.emit(message) }
            }

            "ping" -> socket?.send(RelayFrames.encode("pong", frame.payload))

            "connect.rejected", "error" -> {
                val message = payloadString(frame.payload, "message") ?: "server rejected the relay connection"
                fail(message)
            }
        }
    }

    private fun recordClose(code: Int, reason: String) {
        val text = describeClose(code, reason)
        lastClose = "code=$code, reason=${reason.ifBlank { "-" }}"
        Log.w(TAG, "control socket closed: $lastClose")
        if (_failure.value == null) _failure.value = text
    }

    private fun describeClose(code: Int, reason: String): String = when (code) {
        1000 -> "服务器关闭了连接"
        4002 -> "凭据失效，请重新登录"
        4003 -> "这台设备已在别处连接（被替换）"
        4004 -> "设备已被撤销，请重新配对"
        4008 -> "协议不匹配" + if (reason.isBlank()) "" else "：$reason"
        4009 -> "连接被服务器中断，稍后可重连"
        4010 -> "服务器没有响应心跳"
        4011 -> "服务器不支持此客户端版本"
        1013 -> "服务器暂时不可用（维护或重启中）"
        else -> "连接被关闭（code=$code" + if (reason.isBlank()) "）" else "，$reason）"
    }

    private fun fail(reason: String) {
        if (_failure.value == null) _failure.value = reason
        _phase.value = Phase.Closed
        ready.cancel()
        socket?.close(1001, reason.take(100))
    }
}

private fun payloadString(obj: kotlinx.serialization.json.JsonObject, key: String): String? =
    (obj[key] as? JsonPrimitive)?.content
