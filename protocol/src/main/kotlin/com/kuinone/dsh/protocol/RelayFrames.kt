package com.kuinone.dsh.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Relay control frames: `{v, id, type, timestamp, payload}` sent as text JSON over
 * the relay WebSocket. Mirrors the control frame codec in
 * `ds-harness-remote/packages/protocol/src/index.ts`.
 */
data class ControlFrame(
    val version: Int,
    val id: String,
    val type: String,
    val timestamp: Long,
    val payload: JsonObject,
)

object RelayFrames {
    const val PROTOCOL_VERSION = 1

    fun encode(type: String, payload: JsonObject): String = WireJson.encode(
        buildJsonObject {
            put("v", PROTOCOL_VERSION)
            put("id", WireJson.newMessageId())
            put("type", type)
            put("timestamp", System.currentTimeMillis())
            put("payload", payload)
        },
    ).toString(Charsets.UTF_8)

    fun decode(text: String): ControlFrame {
        val root = WireJson.decode(text).jsonObject
        val type = text(root, "type") ?: throw WireFormatException("Relay frame is missing a type")
        val version = text(root, "v")?.toIntOrNull() ?: PROTOCOL_VERSION
        if (version != PROTOCOL_VERSION) {
            throw WireFormatException("Relay frame version $version is not supported.")
        }
        return ControlFrame(
            version = version,
            id = text(root, "id") ?: "",
            type = type,
            timestamp = text(root, "timestamp")?.toLongOrNull() ?: 0L,
            payload = (root["payload"] as? JsonObject) ?: JsonObject(emptyMap()),
        )
    }

    fun relayPayload(connectionId: String, targetDeviceId: String, counter: Long, ciphertext: String): JsonObject =
        buildJsonObject {
            put("connectionId", connectionId)
            put("targetDeviceId", targetDeviceId)
            put("counter", counter)
            put("ciphertext", ciphertext)
        }

    fun handshakePayload(connectionId: String, targetDeviceId: String, step: Int, data: String): JsonObject =
        buildJsonObject {
            put("connectionId", connectionId)
            put("targetDeviceId", targetDeviceId)
            put("step", step)
            put("data", data)
        }

    private fun text(obj: JsonObject, key: String): String? = (obj[key] as? JsonPrimitive)?.content
}
