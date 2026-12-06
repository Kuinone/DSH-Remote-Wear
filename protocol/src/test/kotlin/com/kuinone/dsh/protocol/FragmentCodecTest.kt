package com.kuinone.dsh.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

/** 48 KiB fragmentation: every Noise plaintext stays under the 65535-byte hard limit. */
class FragmentCodecTest {

    @Test
    fun `small messages travel unfragmented`() {
        val codec = FragmentCodec()
        val message = "hello".toByteArray()
        val frames = codec.encode(message)
        assertEquals(1, frames.size)
        assertArrayEquals(message, frames[0])
        assertArrayEquals(message, FragmentCodec().decode(frames[0]))
    }

    @Test
    fun `large messages are split and reassembled in order`() {
        val codec = FragmentCodec()
        val message = ByteArray(200_000) { (it % 251).toByte() }
        val frames = codec.encode(message)
        assertEquals(5, frames.size)
        frames.forEachIndexed { index, frame ->
            assertTrue("frame $index stays under the noise limit", frame.size <= 65_535)
            if (index == 0) {
                assertArrayEquals(FragmentCodec.MAGIC, frame.copyOfRange(0, 4))
                assertEquals(FragmentCodec.VERSION, frame[4].toInt())
            }
        }
        val receiver = FragmentCodec()
        var reassembled: ByteArray? = null
        for (frame in frames) reassembled = receiver.decode(frame) ?: reassembled
        assertArrayEquals(message, reassembled)
        assertNull("the assembly is dropped once complete", receiver.decode(frames[0]))
    }

    @Test
    fun `out of order fragments are refused rather than trusted`() {
        val codec = FragmentCodec()
        val frames = codec.encode(ByteArray(100_000))
        val receiver = FragmentCodec()
        assertNull(receiver.decode(frames[0]))
        assertThrows(IllegalArgumentException::class.java) { receiver.decode(frames[2]) }
    }

    @Test
    fun `messages above four mebibytes are rejected`() {
        val codec = FragmentCodec()
        val tooBig = ByteArray(FragmentCodec.MAX_SECURE_MESSAGE_BYTES + 1)
        assertThrows(IllegalArgumentException::class.java) { codec.encode(tooBig) }
    }

    @Test
    fun `empty messages are rejected`() {
        assertThrows(IllegalArgumentException::class.java) { FragmentCodec().encode(ByteArray(0)) }
    }

    @Test
    fun `frames with a foreign magic pass through untouched`() {
        val codec = FragmentCodec()
        val frame = "{\"v\":1}".toByteArray(StandardCharsets.UTF_8)
        assertArrayEquals(frame, codec.decode(frame))
    }
}
