package com.kuinone.dsh.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** RFC 8439 §2.8.2 AEAD test vector, guarding our ChaCha20-Poly1305 binding. */
class ChaChaPolyVectorTest {

    @Test
    fun `rfc 8439 aead vector`() {
        val key = (0x80..0x9f).map { it.toByte() }.toByteArray()
        val nonce = byteArrayOf(0x07, 0x00, 0x00, 0x00, 0x40, 0x41, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47)
        val aad = byteArrayOf(0x50, 0x51, 0x52, 0x53, 0xc0.toByte(), 0xc1.toByte(), 0xc2.toByte(), 0xc3.toByte(), 0xc4.toByte(), 0xc5.toByte(), 0xc6.toByte(), 0xc7.toByte())
        val plaintext = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it.".toByteArray(Charsets.US_ASCII)
        val expected = Codec.hexDecode(
            "d31a8d34648e60db7b86afbc53ef7ec2a4aded51296e08fea9e2b5a736ee62d6" +
                "3dbea45e8ca9671282fafb69da92728b1a71de0a9e060b2905d6a5b67ecd3b36" +
                "92ddbd7f2d778b8c9803aee328091b58fab324e4fad675945585808b4831d7bc" +
                "3ff4def08e4b7a9de576d26586cec64b6116" +
                "1ae10b594f09e26a7e902ecbd0600691",
            "vector",
        )
        val ciphertext = ChaChaPoly.encrypt(key, nonce, aad, plaintext)
        assertArrayEquals(expected, ciphertext)
        assertArrayEquals(plaintext, ChaChaPoly.decrypt(key, nonce, aad, ciphertext))
    }

    /** RFC 8439 Appendix A.5: real 265-byte ciphertext with a 12-byte AAD and 11-byte nonce. */
    @Test
    fun `rfc 8439 appendix a5 decrypts and re-encrypts byte exact`() {
        val key = Codec.hexDecode("1c9240a5eb55d38af333888604f6b5f0473917c1402b80099dca5cbc207075c0", "key")
        val nonce = Codec.hexDecode("000000000102030405060708", "nonce")
        val aad = Codec.hexDecode("f33388860000000000004e91", "aad")
        val sealed = Codec.hexDecode("64a0861575861af460f062c79be643bd5e805cfd345cf389f108670ac76c8cb24c6cfc18755d43eea09ee94e382d26b0bdb7b73c321b0100d4f03b7f355894cf332f830e710b97ce98c8a84abd0b948114ad176e008d33bd60f982b1ff37c8559797a06ef4f0ef61c186324e2b3506383606907b6a7c02b0f9f6157b53c867e4b9166c767b804d46a59b5216cde7a4e99040c5a40433225ee282a1b0a06c523eaf4534d7f83fa1155b0047718cbc546a0d072b04b3564eea1b422273f548271a0bb2316053fa76991955ebd63159434ecebb4e466dae5a1073a6727627097a1049e617d91d361094fa68f0ff77987130305beaba2eda04df997b714d6c6f2c29a6ad5cb4022b02709beead9d67890cbb22392336fea1851f38", "ciphertext")
        val plaintext = ChaChaPoly.decrypt(key, nonce, aad, sealed)
        assertEquals(265, plaintext.size)
        assertTrue(String(plaintext, Charsets.US_ASCII).startsWith("Internet-Drafts are draft documents valid"))
        assertArrayEquals(sealed, ChaChaPoly.encrypt(key, nonce, aad, plaintext))
    }

    @Test
    fun `round trips large multi block payloads`() {
        val key = ByteArray(32) { (it * 7).toByte() }
        val nonce = ChaChaPoly.nonce(9)
        val aad = ByteArray(5) { it.toByte() }
        val payload = ByteArray(256 * 1024) { ((it * 31) xor (it ushr 8)).toByte() }
        val sealed = ChaChaPoly.encrypt(key, nonce, aad, payload)
        assertArrayEquals(payload, ChaChaPoly.decrypt(key, nonce, aad, sealed))
    }

    @Test
    fun `rejects a tampered tag and a wrong aad`() {
        val key = ByteArray(32) { 1 }
        val nonce = ChaChaPoly.nonce(0)
        val sealed = ChaChaPoly.encrypt(key, nonce, "aad".toByteArray(), "hello".toByteArray())
        val tampered = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        val tagFailure = runCatching { ChaChaPoly.decrypt(key, nonce, "aad".toByteArray(), tampered) }
        assertTrue(tagFailure.exceptionOrNull() is ChaChaPolyAuthenticationException)
        val aadFailure = runCatching { ChaChaPoly.decrypt(key, nonce, "bad".toByteArray(), sealed) }
        assertTrue(aadFailure.exceptionOrNull() is ChaChaPolyAuthenticationException)
    }

    @Test
    fun `handles empty plaintext and empty aad`() {
        val key = ByteArray(32) { 9 }
        val nonce = ChaChaPoly.nonce(3)
        val sealed = ChaChaPoly.encrypt(key, nonce, ByteArray(0), ByteArray(0))
        assertTrue(sealed.size == ChaChaPoly.TAG_SIZE)
        assertArrayEquals(ByteArray(0), ChaChaPoly.decrypt(key, nonce, ByteArray(0), sealed))
    }
}
