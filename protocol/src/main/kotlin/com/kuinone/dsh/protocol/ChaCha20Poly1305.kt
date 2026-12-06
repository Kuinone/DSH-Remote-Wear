package com.kuinone.dsh.protocol

import java.math.BigInteger

/**
 * Pure Kotlin RFC 8439 ChaCha20-Poly1305 (IETF AEAD construction).
 *
 * The JCE `ChaCha20-Poly1305` transformation is not available on every Wear OS 2 build — some
 * Conscrypt versions answer `no provider found for chacha20-poly1305` — so the Noise transport
 * cannot rely on a device provider. This implementation is small, dependency-free and verified
 * against RFC 8439 §2.4.2, §2.5.2 and §2.8.2 vectors plus the `noise-ik.json` fixture.
 */
internal object ChaCha20Poly1305 {

    private val SIGMA = intArrayOf(0x61707865, 0x3320646e, 0x79622d32, 0x6b206574)
    private val P = BigInteger.ONE.shiftLeft(130).subtract(BigInteger.valueOf(5))

    fun encrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray {
        require(key.size == 32) { "ChaCha20-Poly1305 key must be 32 bytes" }
        require(nonce.size == 12) { "ChaCha20-Poly1305 nonce must be 12 bytes" }
        val polyKey = polyKey(key, nonce)
        val ciphertext = ByteArray(plaintext.size)
        xorStream(key, nonce, 1, plaintext, ciphertext)
        val tag = tag(polyKey, aad, ciphertext)
        return ciphertext + tag
    }

    fun decrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, ciphertext: ByteArray): ByteArray {
        require(ciphertext.size >= 16) { "ChaCha20-Poly1305 ciphertext is truncated" }
        val polyKey = polyKey(key, nonce)
        val body = ciphertext.copyOfRange(0, ciphertext.size - 16)
        val received = ciphertext.copyOfRange(ciphertext.size - 16, ciphertext.size)
        val expected = tag(polyKey, aad, body)
        if (!Codec.constantTimeEquals(expected, received)) {
            throw ChaChaPolyAuthenticationException("ChaCha20-Poly1305 authentication failed")
        }
        val plaintext = ByteArray(body.size)
        xorStream(key, nonce, 1, body, plaintext)
        return plaintext
    }

    /** First 32 bytes of the counter-zero keystream (the Poly1305 one-time key). */
    private fun polyKey(key: ByteArray, nonce: ByteArray): ByteArray {
        val keystream = ByteArray(64)
        block(key, 0, nonce, keystream, 0)
        return keystream.copyOfRange(0, 32)
    }

    // ---------------------------------------------------------------- ChaCha20

    private fun xorStream(key: ByteArray, nonce: ByteArray, counter: Int, input: ByteArray, output: ByteArray) {
        val keystream = ByteArray(64)
        var offset = 0
        var blockCounter = counter
        while (offset < input.size) {
            block(key, blockCounter, nonce, keystream, 0)
            val take = minOf(64, input.size - offset)
            for (i in 0 until take) {
                output[offset + i] = (input[offset + i].toInt() xor keystream[i].toInt()).toByte()
            }
            offset += take
            blockCounter++
        }
    }

    private fun block(key: ByteArray, counter: Int, nonce: ByteArray, out: ByteArray, offset: Int) {
        val state = IntArray(16)
        System.arraycopy(SIGMA, 0, state, 0, 4)
        for (i in 0 until 8) state[4 + i] = littleEndian32(key, i * 4)
        state[12] = counter
        for (i in 0 until 3) state[13 + i] = littleEndian32(nonce, i * 4)

        val working = state.copyOf()
        repeat(10) {
            quarterRound(working, 0, 4, 8, 12)
            quarterRound(working, 1, 5, 9, 13)
            quarterRound(working, 2, 6, 10, 14)
            quarterRound(working, 3, 7, 11, 15)
            quarterRound(working, 0, 5, 10, 15)
            quarterRound(working, 1, 6, 11, 12)
            quarterRound(working, 2, 7, 8, 13)
            quarterRound(working, 3, 4, 9, 14)
        }
        for (i in 0 until 16) {
            val word = working[i] + state[i]
            out[offset + i * 4] = word.toByte()
            out[offset + i * 4 + 1] = (word ushr 8).toByte()
            out[offset + i * 4 + 2] = (word ushr 16).toByte()
            out[offset + i * 4 + 3] = (word ushr 24).toByte()
        }
    }

    private fun quarterRound(s: IntArray, a: Int, b: Int, c: Int, d: Int) {
        s[a] += s[b]; s[d] = Integer.rotateLeft(s[d] xor s[a], 16)
        s[c] += s[d]; s[b] = Integer.rotateLeft(s[b] xor s[c], 12)
        s[a] += s[b]; s[d] = Integer.rotateLeft(s[d] xor s[a], 8)
        s[c] += s[d]; s[b] = Integer.rotateLeft(s[b] xor s[c], 7)
    }

    private fun littleEndian32(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)

    // --------------------------------------------------------------- Poly1305

    private fun tag(polyKey: ByteArray, aad: ByteArray, ciphertext: ByteArray): ByteArray {
        val mac = ByteArray(aad.size + pad16(aad.size) + ciphertext.size + pad16(ciphertext.size) + 16)
        var cursor = 0
        aad.copyInto(mac, cursor); cursor += aad.size
        cursor += pad16(aad.size)
        ciphertext.copyInto(mac, cursor); cursor += ciphertext.size
        cursor += pad16(ciphertext.size)
        writeLittleEndian64(mac, cursor, aad.size.toLong())
        writeLittleEndian64(mac, cursor + 8, ciphertext.size.toLong())
        return mac(polyKey, mac)
    }

    private fun mac(key: ByteArray, data: ByteArray): ByteArray {
        val r = BigInteger(1, key.copyOfRange(0, 16).also { clamp(it) }.reversedArray())
        val s = BigInteger(1, key.copyOfRange(16, 32).reversedArray())
        var acc = BigInteger.ZERO
        var offset = 0
        while (offset < data.size) {
            val take = minOf(16, data.size - offset)
            val n = ByteArray(take + 1)
            System.arraycopy(data, offset, n, 0, take)
            n[take] = 1
            acc = acc.add(BigInteger(1, n.reversedArray())).multiply(r).mod(P)
            offset += take
        }
        acc = acc.add(s).mod(BigInteger.ONE.shiftLeft(128))
        // acc < 2^128, so `toByteArray()` holds at most 16 big-endian bytes; reverse into little-endian.
        val body = acc.toByteArray()
        val little = ByteArray(16)
        for (i in 0 until minOf(16, body.size)) {
            little[i] = body[body.size - 1 - i]
        }
        return little
    }

    private fun clamp(r: ByteArray) {
        r[3] = (r[3].toInt() and 15).toByte()
        r[7] = (r[7].toInt() and 15).toByte()
        r[11] = (r[11].toInt() and 15).toByte()
        r[15] = (r[15].toInt() and 15).toByte()
        r[4] = (r[4].toInt() and 252).toByte()
        r[8] = (r[8].toInt() and 252).toByte()
        r[12] = (r[12].toInt() and 252).toByte()
    }

    private fun pad16(length: Int): Int = (16 - (length % 16)) % 16

    private fun writeLittleEndian64(out: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) out[offset + i] = (value ushr (8 * i)).toByte()
    }
}

class ChaChaPolyAuthenticationException(message: String) : Exception(message)
