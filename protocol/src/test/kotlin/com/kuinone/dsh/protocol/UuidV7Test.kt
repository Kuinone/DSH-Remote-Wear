package com.kuinone.dsh.protocol

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UuidV7Test {

    private val shape = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")

    @Test
    fun `generates a lowercase uuidv7`() {
        val id = UuidV7.newDeviceId()
        assertTrue("unexpected shape: $id", shape.matches(id))
    }

    @Test
    fun `identifiers are time ordered by their timestamp prefix`() {
        val first = UuidV7.newDeviceId()
        Thread.sleep(5)
        val second = UuidV7.newDeviceId()
        assertTrue("$first should sort before $second", first.substring(0, 13) <= second.substring(0, 13))
        assertTrue(first.substring(0, 8).toLong(16) <= second.substring(0, 8).toLong(16))
    }

    @Test
    fun `generated identifiers are accepted by the server contract`() {
        repeat(50) { assertTrue(UuidV7.isServerDeviceId(UuidV7.newDeviceId())) }
    }

    @Test
    fun `rejects the legacy wear prefix and other shapes`() {
        assertFalse(UuidV7.isServerDeviceId("wear-8f14e45f-ceea-467f-9f9b-3bd6b0d0a0d0"))
        assertFalse(UuidV7.isServerDeviceId("8f14e45f-ceea-467f-9f9b-3bd6b0d0a0d0")) // uuidv4
        assertFalse(UuidV7.isServerDeviceId(""))
    }

    @Test
    fun `accepts ulids as well`() {
        assertTrue(UuidV7.isServerDeviceId("01ARZ3NDEKTSV4RRFFQ69G5FAV"))
    }
}
