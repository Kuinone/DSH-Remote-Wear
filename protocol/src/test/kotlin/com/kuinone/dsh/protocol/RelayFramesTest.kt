package com.kuinone.dsh.protocol

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayFramesTest {

    @Test
    fun `frames carry the protocol envelope`() {
        val text = RelayFrames.encode("hello", RelayFrames.relayPayload("c-1", "host-1", 0, "AAAA"))
        val frame = RelayFrames.decode(text)
        assertEquals(1, frame.version)
        assertEquals("hello", frame.type)
        assertTrue("id must be a UUID or ULID: ${frame.id}", UuidV7.isServerDeviceId(frame.id))
        assertTrue(frame.id.length >= 8)
        assertEquals("c-1", frame.payload.getValue("connectionId").jsonPrimitive.content)
        assertEquals(0L, frame.payload.getValue("counter").jsonPrimitive.content.toLong())
    }

    @Test
    fun `unknown versions are rejected`() {
        assertThrows(WireFormatException::class.java) {
            RelayFrames.decode("""{"v":2,"id":"x","type":"hello","timestamp":1,"payload":{}}""")
        }
    }

    @Test
    fun `missing type is rejected`() {
        assertThrows(WireFormatException::class.java) {
            RelayFrames.decode("""{"v":1,"id":"x","timestamp":1,"payload":{}}""")
        }
    }
}
