package com.kuinone.dsh.protocol

/**
 * RFC 8439 ChaCha20-Poly1305 AEAD with the 96-bit Noise nonce, producing
 * `ciphertext || 16-byte tag` (the layout libsodium's IETF construction returns).
 *
 * Delegates to the pure Kotlin engine in [ChaCha20Poly1305]: JCE providers on Wear OS 2 cannot be
 * assumed to offer `ChaCha20-Poly1305` (some builds answer `no provider found for chacha20-poly1305`).
 */
object ChaChaPoly {

    const val KEY_SIZE = 32
    const val TAG_SIZE = 16
    const val NONCE_SIZE = 12

    fun encrypt(key: ByteArray, nonce: ByteArray, associatedData: ByteArray, plaintext: ByteArray): ByteArray =
        ChaCha20Poly1305.encrypt(key, nonce, associatedData, plaintext)

    /** @throws ChaChaPolyAuthenticationException when authentication fails. */
    fun decrypt(key: ByteArray, nonce: ByteArray, associatedData: ByteArray, ciphertext: ByteArray): ByteArray =
        ChaCha20Poly1305.decrypt(key, nonce, associatedData, ciphertext)

    /** Encodes a 64-bit little-endian Noise counter as the 96-bit nonce. */
    fun nonce(counter: Long): ByteArray {
        val nonce = ByteArray(NONCE_SIZE)
        var value = counter
        for (index in 4 until NONCE_SIZE) {
            nonce[index] = (value and 0xff).toByte()
            value = value ushr 8
        }
        return nonce
    }
}
