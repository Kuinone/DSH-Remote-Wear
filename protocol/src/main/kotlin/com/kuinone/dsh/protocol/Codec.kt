package com.kuinone.dsh.protocol

import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Canonical binary/string codecs shared by the wire format, Noise handshake and
 * pairing proof. Everything here is byte-exact against the reference
 * implementation in `ds-harness-remote/packages/protocol` and `packages/crypto`.
 */
object Codec {

    private val base64UrlEncoder: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    private val base64UrlDecoder: Base64.Decoder = Base64.getUrlDecoder()
    private val hexChars = "0123456789abcdef".toCharArray()

    fun b64u(bytes: ByteArray): String = base64UrlEncoder.encodeToString(bytes)

    /**
     * Decodes unpadded canonical base64url. Rejects padding, the standard
     * (non-url) alphabet and non-canonical trailing bits, because the server and
     * host compare proofs over these exact bytes.
     */
    fun b64uDecode(text: String, field: String): ByteArray {
        require(text.isNotEmpty()) { "$field is empty" }
        for (index in text.indices) {
            val char = text[index]
            val valid = char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9' || char == '-' || char == '_'
            require(valid) { "$field is not canonical base64url" }
        }
        val decoded = try {
            base64UrlDecoder.decode(text)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("$field is not canonical base64url", error)
        }
        require(b64u(decoded) == text) { "$field is not canonical base64url" }
        return decoded
    }

    fun hex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (index in bytes.indices) {
            val value = bytes[index].toInt() and 0xff
            out[index * 2] = hexChars[value ushr 4]
            out[index * 2 + 1] = hexChars[value and 0x0f]
        }
        return String(out)
    }

    fun hexDecode(text: String, field: String): ByteArray {
        require(text.length % 2 == 0) { "$field is not lowercase hex" }
        val out = ByteArray(text.length / 2)
        for (index in out.indices) {
            val high = hexValue(text[index * 2], field)
            val low = hexValue(text[index * 2 + 1], field)
            out[index] = ((high shl 4) or low).toByte()
        }
        return out
    }

    private fun hexValue(char: Char, field: String): Int = when (char) {
        in '0'..'9' -> char - '0'
        in 'a'..'f' -> char - 'a' + 10
        else -> throw IllegalArgumentException("$field is not lowercase hex")
    }

    fun constantTimeEquals(left: ByteArray, right: ByteArray): Boolean {
        if (left.size != right.size) return false
        var difference = 0
        for (index in left.indices) difference = difference or (left[index].toInt() xor right[index].toInt())
        return difference == 0
    }

    fun utf8(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /** RFC 5869 HKDF with SHA-256. */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..(255 * 32)) { "invalid HKDF length" }
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(effectiveSalt, ikm)
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val input = ByteArray(previous.size + info.size + 1)
            previous.copyInto(input, 0)
            info.copyInto(input, previous.size)
            input[input.size - 1] = counter.toByte()
            previous = hmacSha256(prk, input)
            val take = minOf(previous.size, length - offset)
            previous.copyInto(out, offset, 0, take)
            offset += take
            counter += 1
        }
        return out
    }
}
