package com.kuinone.dsh.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WireJsonTest {

    @Test
    fun `duplicate keys are rejected`() {
        assertThrows(WireFormatException::class.java) { WireJson.decode("""{"a":1,"a":2}""".toByteArray()) }
    }

    @Test
    fun `nested duplicate keys are rejected`() {
        assertThrows(WireFormatException::class.java) {
            WireJson.decode("""{"a":{"b":1,"b":2}}""".toByteArray())
        }
    }

    @Test
    fun `envelopes round trip`() {
        val encoded = WireJson.encode(
            WireJson.obj(
                "v" to WireJson.number(1),
                "type" to WireJson.string("rpc.request"),
            ),
        )
        val decoded = WireJson.decode(encoded) as JsonObject
        assertEquals("rpc.request", (decoded["type"] as JsonPrimitive).content)
        assertEquals(1L, (decoded["v"] as JsonPrimitive).long)
    }

    @Test
    fun `base64url decoding is strict`() {
        assertEquals("hello", String(Codec.b64uDecode("aGVsbG8", "test"), Charsets.UTF_8))
        assertThrows(IllegalArgumentException::class.java) { Codec.b64uDecode("aGVsbG8=", "test") }
        assertThrows(IllegalArgumentException::class.java) { Codec.b64uDecode("aGVsbG8+", "test") }
    }

    @Test
    fun `message ids are uuid or ulid shaped`() {
        repeat(20) {
            val id = WireJson.newMessageId()
            assertTrue("unexpected id: $id", UuidV7.isServerDeviceId(id))
        }
    }
}
