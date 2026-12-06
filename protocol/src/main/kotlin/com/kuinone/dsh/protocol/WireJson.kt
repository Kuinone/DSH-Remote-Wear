package com.kuinone.dsh.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Canonical wire JSON, matching `parseWireJson` in
 * `ds-harness-remote/packages/protocol/src/wire-json.ts`: duplicate object keys
 * and invalid UTF-8 are rejected because the host treats them as an attack.
 */
object WireJson {

    fun encode(element: JsonElement): ByteArray = Codec.utf8(element.toString())

    fun decode(bytes: ByteArray): JsonElement {
        val text = try {
            bytes.toString(Charsets.UTF_8)
        } catch (error: Exception) {
            throw WireFormatException("Invalid wire JSON.", error)
        }
        return decode(text)
    }

    fun decode(text: String): JsonElement {
        rejectDuplicateKeys(text)
        return try {
            kotlinx.serialization.json.Json.parseToJsonElement(text)
        } catch (error: Exception) {
            throw WireFormatException("Invalid wire JSON.", error)
        }
    }

    private fun rejectDuplicateKeys(text: String) {
        val objects = ArrayDeque<MutableSet<String>?>()
        var index = 0
        while (index < text.length) {
            when (text[index]) {
                '{' -> objects.addLast(HashSet())
                '[' -> objects.addLast(null)
                '}', ']' -> if (objects.isNotEmpty()) objects.removeLast()
                '"' -> {
                    val start = index
                    index += 1
                    while (index < text.length) {
                        when (text[index]) {
                            '\\' -> index += 1
                            '"' -> break
                        }
                        index += 1
                    }
                    var next = index + 1
                    while (next < text.length && text[next].isWhitespace()) next += 1
                    if (next < text.length && text[next] == ':') {
                        val keys = objects.lastOrNull()
                        if (keys != null) {
                            val key = try {
                                (kotlinx.serialization.json.Json.parseToJsonElement(text.substring(start, index + 1)) as JsonPrimitive).content
                            } catch (error: Exception) {
                                throw WireFormatException("Invalid wire JSON.", error)
                            }
                            if (!keys.add(key)) throw WireFormatException("Duplicate JSON field.")
                        }
                    }
                }
            }
            index += 1
        }
    }

    fun obj(vararg pairs: Pair<String, JsonElement?>): JsonObject =
        JsonObject(pairs.filter { it.second != null }.associate { it.first to it.second!! })

    fun string(value: String): JsonPrimitive = JsonPrimitive(value)
    fun number(value: Long): JsonPrimitive = JsonPrimitive(value)
    fun bool(value: Boolean): JsonPrimitive = JsonPrimitive(value)

    fun JsonObject?.stringOrNull(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content

    fun JsonObject?.longOrNull(key: String): Long? =
        (this?.get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toLongOrNull()

    fun JsonObject?.doubleOrNull(key: String): Double? =
        (this?.get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toDoubleOrNull()

    fun JsonObject?.boolOrNull(key: String): Boolean? =
        (this?.get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toBooleanStrictOrNull()

    fun JsonObject?.objOrNull(key: String): JsonObject? = (this?.get(key) as? JsonObject)
    fun JsonObject?.arrayOrNull(key: String): JsonArray? = (this?.get(key) as? JsonArray)

    /**
     * Envelope ids must be a UUID or a ULID: the Server rejects control frames whose `id` is
     * anything else and closes with `4008 协议不匹配：id must be a UUID or ULID`.
     */
    fun newMessageId(): String = UuidV7.newUuid()
}

class WireFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Structured error returned by the Host: `{code, message, retryable?, details?}`. */
class RpcFailure(
    val code: String,
    override val message: String,
    val retryable: Boolean = false,
    val details: JsonElement? = null,
) : Exception(message)
