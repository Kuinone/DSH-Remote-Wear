package com.kuinone.dsh.protocol

/**
 * Port of `SecureMessageCodec` from `ds-harness-remote/packages/protocol/src/index.ts`.
 *
 * Noise transport messages are capped at 65,535 bytes, so application messages
 * larger than 48 KiB are split into `DSHF` fragments before encryption and
 * reassembled after decryption. Oddly-sized results (long session histories)
 * arrive through this path, so the header layout must match exactly:
 *
 * ```
 * 0..3   magic  'D' 'S' 'H' 'F'
 * 4      version (1)
 * 5..8   messageId   uint32 BE
 * 9..10  index       uint16 BE
 * 11..12 total       uint16 BE
 * 13..16 totalBytes  uint32 BE
 * 17..   chunk
 * ```
 */
class FragmentCodec {

    private var nextMessageId = 1
    private val assemblies = LinkedHashMap<Int, Assembly>()

    fun encode(message: ByteArray): List<ByteArray> {
        require(message.isNotEmpty()) { "Secure message must not be empty." }
        require(message.size <= MAX_SECURE_MESSAGE_BYTES) { "Secure message exceeds the reassembly limit." }
        if (message.size <= CHUNK_BYTES) return listOf(message)

        val messageId = nextMessageId
        nextMessageId = if (messageId == Int.MAX_VALUE) 1 else messageId + 1
        val total = (message.size + CHUNK_BYTES - 1) / CHUNK_BYTES
        val frames = ArrayList<ByteArray>(total)
        for (index in 0 until total) {
            val start = index * CHUNK_BYTES
            val end = minOf(message.size, start + CHUNK_BYTES)
            val chunk = message.copyOfRange(start, end)
            val frame = ByteArray(HEADER_BYTES + chunk.size)
            MAGIC.copyInto(frame, 0)
            frame[4] = VERSION.toByte()
            putUInt32(frame, 5, messageId)
            putUInt16(frame, 9, index)
            putUInt16(frame, 11, total)
            putUInt32(frame, 13, message.size)
            chunk.copyInto(frame, HEADER_BYTES)
            frames += frame
        }
        return frames
    }

    /** @return the complete message, or null while more fragments are outstanding. */
    fun decode(frame: ByteArray): ByteArray? {
        if (!isFragment(frame)) return frame
        if (frame.size < HEADER_BYTES || frame[4].toInt() != VERSION) {
            throw IllegalArgumentException("Secure fragment header is invalid.")
        }
        val messageId = getUInt32(frame, 5)
        val index = getUInt16(frame, 9)
        val total = getUInt16(frame, 11)
        val totalBytes = getUInt32(frame, 13)
        if (messageId == 0 || total < 2 || index >= total || totalBytes <= CHUNK_BYTES ||
            totalBytes > MAX_SECURE_MESSAGE_BYTES ||
            total != (totalBytes + CHUNK_BYTES - 1) / CHUNK_BYTES
        ) {
            throw IllegalArgumentException("Secure fragment metadata is invalid.")
        }
        val expectedChunkBytes = minOf(CHUNK_BYTES, totalBytes - index * CHUNK_BYTES)
        val chunk = frame.copyOfRange(HEADER_BYTES, frame.size)
        if (chunk.size != expectedChunkBytes) throw IllegalArgumentException("Secure fragment length is invalid.")

        val assembly = assemblies[messageId] ?: run {
            if (index != 0 || assemblies.size >= MAX_IN_FLIGHT) {
                throw IllegalArgumentException("Secure fragment sequence is invalid.")
            }
            Assembly(total, totalBytes).also { assemblies[messageId] = it }
        }
        if (assembly.total != total || assembly.totalBytes != totalBytes || index != assembly.chunks.size) {
            assemblies.remove(messageId)
            throw IllegalArgumentException("Secure fragment sequence is invalid.")
        }
        assembly.chunks += chunk
        assembly.receivedBytes += chunk.size
        if (assembly.chunks.size < total) return null
        assemblies.remove(messageId)
        if (assembly.receivedBytes != totalBytes) throw IllegalArgumentException("Secure message length is invalid.")
        val message = ByteArray(totalBytes)
        var offset = 0
        for (part in assembly.chunks) {
            part.copyInto(message, offset)
            offset += part.size
        }
        return message
    }

    fun reset() {
        nextMessageId = 1
        assemblies.clear()
    }

    private fun isFragment(frame: ByteArray): Boolean {
        if (frame.size < MAGIC.size) return false
        for (index in MAGIC.indices) if (frame[index] != MAGIC[index]) return false
        return true
    }

    private class Assembly(val total: Int, val totalBytes: Int) {
        var receivedBytes = 0
        val chunks = ArrayList<ByteArray>()
    }

    companion object {
        val MAGIC = byteArrayOf(0x44, 0x53, 0x48, 0x46) // "DSHF"
        const val VERSION = 1
        const val HEADER_BYTES = 17
        const val CHUNK_BYTES = 48 * 1024
        const val MAX_SECURE_MESSAGE_BYTES = 4 * 1024 * 1024
        const val MAX_IN_FLIGHT = 8

        private fun putUInt16(target: ByteArray, offset: Int, value: Int) {
            target[offset] = (value ushr 8).toByte()
            target[offset + 1] = value.toByte()
        }

        private fun putUInt32(target: ByteArray, offset: Int, value: Int) {
            target[offset] = (value ushr 24).toByte()
            target[offset + 1] = (value ushr 16).toByte()
            target[offset + 2] = (value ushr 8).toByte()
            target[offset + 3] = value.toByte()
        }

        private fun getUInt16(source: ByteArray, offset: Int): Int =
            ((source[offset].toInt() and 0xff) shl 8) or (source[offset + 1].toInt() and 0xff)

        private fun getUInt32(source: ByteArray, offset: Int): Int =
            ((source[offset].toInt() and 0xff) shl 24) or
                ((source[offset + 1].toInt() and 0xff) shl 16) or
                ((source[offset + 2].toInt() and 0xff) shl 8) or
                (source[offset + 3].toInt() and 0xff)
    }
}
