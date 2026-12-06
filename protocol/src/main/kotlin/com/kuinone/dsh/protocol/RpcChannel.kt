package com.kuinone.dsh.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import com.kuinone.dsh.protocol.WireJson.boolOrNull
import com.kuinone.dsh.protocol.WireJson.objOrNull
import com.kuinone.dsh.protocol.WireJson.stringOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The authenticated business channel: `{v,id,type,timestamp,payload}` messages
 * from `ds-harness-remote/packages/protocol/src/index.ts`.
 *
 * Types are `rpc.request`, `rpc.response`, `rpc.error` and `event`; a single
 * channel carries unary calls and the frames of every Harness stream.
 */
class RpcChannel(
    private val send: (ByteArray) -> Unit,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonElement>>()
    private val eventListeners = CopyOnWriteArraySet<(JsonObject) -> Unit>()
    private val closeListeners = CopyOnWriteArraySet<(Throwable?) -> Unit>()

    @Volatile
    private var closedWith: Throwable? = null

    val isClosed: Boolean get() = closedWith != null

    fun onEvent(listener: (JsonObject) -> Unit): () -> Unit {
        eventListeners.add(listener)
        return { eventListeners.remove(listener) }
    }

    fun onClose(listener: (Throwable?) -> Unit): () -> Unit {
        closeListeners.add(listener)
        closedWith?.let { listener(it) }
        return { closeListeners.remove(listener) }
    }

    suspend fun call(method: String, params: JsonElement?, timeoutMs: Long = 30_000): JsonElement {
        closedWith?.let { throw it }
        val id = WireJson.newMessageId()
        val deferred = CompletableDeferred<JsonElement>()
        pending[id] = deferred
        val message = WireJson.obj(
            "v" to WireJson.number(1),
            "id" to WireJson.string(id),
            "type" to WireJson.string("rpc.request"),
            "timestamp" to WireJson.number(clock()),
            "payload" to WireJson.obj(
                "method" to WireJson.string(method),
                "params" to (params ?: JsonObject(emptyMap())),
            ),
        )
        try {
            send(WireJson.encode(message))
        } catch (error: Throwable) {
            pending.remove(id)
            throw error
        }
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (error: TimeoutCancellationException) {
            pending.remove(id)
            throw RpcFailure("TIMEOUT", "The Host did not answer $method in time.")
        } finally {
            pending.remove(id)
        }
    }

    /** Feeds one decrypted application message. Call from a single reader. */
    fun feed(bytes: ByteArray) {
        val message = WireJson.decode(bytes) as? JsonObject
            ?: throw WireFormatException("Invalid remote message.")
        val type = message.stringOrNull("type") ?: throw WireFormatException("Invalid remote message.")
        val payload: JsonObject = message.objOrNull("payload") ?: return
        when (type) {
            "rpc.response" -> {
                val requestId = payload.stringOrNull("requestId") ?: return
                pending.remove(requestId)?.complete(payload["result"] ?: JsonNull)
            }
            "rpc.error" -> {
                val requestId = payload.stringOrNull("requestId") ?: return
                val failure = RpcFailure(
                    code = payload.stringOrNull("code") ?: "UNKNOWN",
                    message = payload.stringOrNull("message") ?: "The Host rejected the request.",
                    retryable = payload.boolOrNull("retryable") ?: false,
                    details = payload["details"],
                )
                pending.remove(requestId)?.completeExceptionally(failure)
            }
            "event" -> {
                for (listener in eventListeners) {
                    runCatching { listener(payload) }
                }
            }
            else -> throw WireFormatException("Unknown remote message type.")
        }
    }

    fun fail(cause: Throwable?) {
        if (closedWith != null) return
        closedWith = cause ?: RpcFailure("TRANSPORT_CLOSED", "The remote transport closed.")
        val error = closedWith!!
        for (entry in pending.values) error.let { entry.completeExceptionally(it) }
        pending.clear()
        for (listener in closeListeners) runCatching { listener(error) }
    }
}
