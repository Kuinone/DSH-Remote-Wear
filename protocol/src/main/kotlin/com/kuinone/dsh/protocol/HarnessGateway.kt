package com.kuinone.dsh.protocol

import com.kuinone.dsh.protocol.WireJson.arrayOrNull
import com.kuinone.dsh.protocol.WireJson.boolOrNull
import com.kuinone.dsh.protocol.WireJson.objOrNull
import com.kuinone.dsh.protocol.WireJson.stringOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * The DSH Harness gateway: unary `harness.remote.call` and streaming
 * `harness.remote.stream.open` on top of [RpcChannel].
 *
 * Result envelopes are the Typert union `{ok:true, value}` / `{ok:false, error}`
 * (see `parseRpcResult` in `ds-harness-remote/packages/plugin/src/remote-typert-gateway.ts`).
 */
class HarnessGateway(
    private val rpc: RpcChannel,
    private val scope: CoroutineScope,
) {
    val capabilities = LinkedHashSet<String>()

    suspend fun describe() {
        val description = rpc.call("harness.transport.describe", JsonObject(emptyMap()))
        val list = (description as? JsonObject)?.arrayOrNull("capabilities") ?: return
        capabilities.clear()
        for (item in list) (item as? JsonPrimitive)?.content?.let { capabilities += it }
    }

    /** Unary endpoint call, e.g. `session/list` with `{args: {...}}`. */
    suspend fun call(endpoint: String, args: JsonElement? = null, timeoutMs: Long = 30_000): JsonElement {
        val params = buildJsonObject {
            put("endpoint", endpoint)
            put("payload", buildJsonObject { put("args", args ?: JsonObject(emptyMap())) })
        }
        return unwrap(rpc.call("harness.remote.call", params, timeoutMs))
    }

    /**
     * Opens a streaming endpoint such as `session/follow` or `$events`.
     * Values are emitted in order; the flow completes when the host closes it.
     */
    fun open(endpoint: String, args: JsonElement? = null): Flow<JsonElement> = callbackFlow {
        val streamId = UUID.randomUUID().toString()
        val remote = rpc
        var serverClosed = false

        val unsubscribe = remote.onEvent { payload ->
            val event = payload.stringOrNull("event")
            val data = payload.objOrNull("data")
            if (data == null) return@onEvent
            if (data.stringOrNull("streamId") != streamId) return@onEvent
            when (event) {
                "harness.remote.frame" -> {
                    if (data.boolOrNull("hasValue") != true) return@onEvent
                    if (data.containsKey("transfer")) return@onEvent
                    trySend(data["value"] ?: JsonNull)
                }
                "harness.remote.stream.closed" -> {
                    serverClosed = true
                    if (data.stringOrNull("reason") == "failed") {
                        val failure = data.objOrNull("failure")
                        close(
                            RpcFailure(
                                code = failure.stringOrNull("code") ?: "internal",
                                message = failure.stringOrNull("message") ?: "The remote Harness stream failed.",
                                details = failure?.get("details"),
                            ),
                        )
                    } else {
                        close()
                    }
                }
            }
        }

        try {
            remote.call(
                "harness.remote.stream.open",
                buildJsonObject {
                    put("streamId", streamId)
                    put("endpoint", endpoint)
                    put("payload", buildJsonObject { put("args", args ?: JsonObject(emptyMap())) })
                },
            )
        } catch (error: Throwable) {
            unsubscribe()
            close(if (error is RpcFailure) error else RpcFailure("STREAM_OPEN_FAILED", error.message ?: "stream failed"))
        }

        awaitClose {
            unsubscribe()
            if (!serverClosed) {
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        remote.call(
                            "harness.remote.stream.close",
                            buildJsonObject { put("streamId", streamId) },
                            5_000,
                        )
                    }
                }
            }
        }
    }

    private fun unwrap(result: JsonElement): JsonElement {
        val obj = result as? JsonObject
            ?: throw RpcFailure("INVALID_RESULT", "The Host returned an invalid gateway result.")
        return when (obj.boolOrNull("ok")) {
            true -> obj["value"] ?: JsonNull
            false -> {
                val error = obj.objOrNull("error")
                throw RpcFailure(
                    code = error.stringOrNull("code") ?: "UNKNOWN",
                    message = error.stringOrNull("message") ?: "The Host rejected the request.",
                    details = error?.get("details"),
                )
            }
            else -> throw RpcFailure("INVALID_RESULT", "The Host returned an invalid gateway result.")
        }
    }
}
