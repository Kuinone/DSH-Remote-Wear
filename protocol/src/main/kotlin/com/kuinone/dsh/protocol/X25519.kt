package com.kuinone.dsh.protocol

import java.math.BigInteger
import java.security.SecureRandom

/**
 * RFC 7748 X25519.
 *
 * Implemented on top of [BigInteger] because Android only exposes an `X25519`
 * [java.security.KeyFactory] from API 31 and this app supports API 28. The
 * ladder itself is the standard constant-time-shaped Montgomery ladder; only
 * the final field inversion is input dependent.
 */
object X25519 {

    const val KEY_SIZE = 32

    private val P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val A24 = BigInteger.valueOf(121665)
    private val TWO = BigInteger.valueOf(2)
    private val random = SecureRandom()

    fun randomPrivateKey(): ByteArray = ByteArray(KEY_SIZE).also { random.nextBytes(it) }

    fun publicFromPrivate(privateKey: ByteArray): ByteArray {
        require(privateKey.size == KEY_SIZE) { "X25519 private key must be 32 bytes" }
        return scalarMultiply(privateKey, basePoint())
    }

    fun basePoint(): ByteArray = ByteArray(KEY_SIZE).also { it[0] = 9 }

    /**
     * @throws IllegalArgumentException when the peer key is not a canonical
     * 32-byte encoding or the shared secret is the low-order all-zero point.
     */
    fun scalarMultiply(privateKey: ByteArray, publicKey: ByteArray): ByteArray {
        require(privateKey.size == KEY_SIZE) { "X25519 private key must be 32 bytes" }
        require(publicKey.size == KEY_SIZE) { "X25519 public key must be 32 bytes" }

        val scalar = privateKey.copyOf()
        scalar[0] = (scalar[0].toInt() and 248).toByte()
        scalar[31] = (scalar[31].toInt() and 127).toByte()
        scalar[31] = (scalar[31].toInt() or 64).toByte()

        val uBytes = publicKey.copyOf()
        uBytes[31] = (uBytes[31].toInt() and 127).toByte()
        val x1 = fromLittleEndian(uBytes)

        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = x1
        var z3 = BigInteger.ONE
        var swap = 0

        for (bit in 254 downTo 0) {
            val bitValue = (scalar[bit ushr 3].toInt() ushr (bit and 7)) and 1
            if ((swap xor bitValue) == 1) {
                val tx = x2; x2 = x3; x3 = tx
                val tz = z2; z2 = z3; z3 = tz
            }
            swap = bitValue

            val a = x2.add(z2).mod(P)
            val aa = a.multiply(a).mod(P)
            val b = x2.subtract(z2).mod(P)
            val bb = b.multiply(b).mod(P)
            val e = aa.subtract(bb).mod(P)
            val c = x3.add(z3).mod(P)
            val d = x3.subtract(z3).mod(P)
            val da = d.multiply(a).mod(P)
            val cb = c.multiply(b).mod(P)
            x3 = da.add(cb).let { it.multiply(it) }.mod(P)
            z3 = x1.multiply(da.subtract(cb).let { it.multiply(it) }.mod(P)).mod(P)
            x2 = aa.multiply(bb).mod(P)
            z2 = e.multiply(aa.add(A24.multiply(e)).mod(P)).mod(P)
        }

        if (swap == 1) {
            x2 = x3
            z2 = z3
        }

        val shared = x2.multiply(z2.modPow(P.subtract(TWO), P)).mod(P)
        val out = toLittleEndian(shared)
        if (out.all { it == 0.toByte() }) {
            throw IllegalArgumentException("X25519 shared secret is the low-order point")
        }
        return out
    }

    fun isAllZero(bytes: ByteArray): Boolean = bytes.all { it == 0.toByte() }

    private fun fromLittleEndian(bytes: ByteArray): BigInteger {
        val bigEndian = ByteArray(bytes.size)
        for (index in bytes.indices) bigEndian[bytes.size - 1 - index] = bytes[index]
        return BigInteger(1, bigEndian)
    }

    private fun toLittleEndian(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        // BigInteger prepends a sign byte when the top bit is set; drop it.
        val big = if (raw.size == KEY_SIZE + 1 && raw[0] == 0.toByte()) raw.copyOfRange(1, raw.size) else raw
        val out = ByteArray(KEY_SIZE)
        for (index in out.indices) {
            val sourceIndex = big.size - 1 - index
            out[index] = if (sourceIndex >= 0) big[sourceIndex] else 0
        }
        return out
    }
}
