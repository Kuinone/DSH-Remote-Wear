package com.kuinone.dsh.protocol

import java.security.MessageDigest

/**
 * Noise_IK_25519_ChaChaPoly_SHA256, initiator = watch, responder = DSH host.
 *
 * Mirrors `ds-harness-remote/packages/crypto/src/noise.ts`, which drives the
 * plain `Noise_IK_25519_ChaChaPoly_SHA256` suite of clatterjs. The wire bytes are
 * therefore the specification bytes exactly, which `NoiseIkVectorTest` proves
 * against `fixtures/crypto/v1/noise-ik.json`.
 *
 * IK pattern:
 * ```
 *   <- s
 *   -> e, es, s, ss
 *   <- e, ee, se
 * ```
 */
class NoiseIkHandshake(
    private val initiator: Boolean,
    localPrivateKey: ByteArray,
    localPublicKey: ByteArray,
    private val remotePublicKey: ByteArray,
    prologue: ByteArray,
    /** Test seam only: forces the first generated ephemeral key. */
    private val ephemeralPrivateKeyOverride: ByteArray? = null,
) {
    private val localPrivate = localPrivateKey.copyOf()
    private val localPublic = localPublicKey.copyOf()
    private val expectedRemoteStatic = remotePublicKey.copyOf()

    private var handshakeHash: ByteArray
    private var chainingKey: ByteArray
    private var cipherKey: ByteArray? = null
    private var nonce: Long = 0

    private var localEphemeralPrivate: ByteArray? = null
    private var remoteEphemeralPublic: ByteArray? = null
    /** 0 = nothing exchanged, 1 = message 1 done, 2 = handshake complete. */
    private var step = 0
    private var ephemeralOverrideUsed = false
    private var destroyed = false

    init {
        require(localPrivate.size == 32) { "local private key must be 32 bytes" }
        require(localPublic.size == 32) { "local public key must be 32 bytes" }
        require(remotePublicKey.size == 32) { "remote static key must be 32 bytes" }

        val protocolName = PROTOCOL_NAME.toByteArray(Charsets.US_ASCII)
        handshakeHash = ByteArray(32)
        protocolName.copyInto(handshakeHash, 0, 0, minOf(protocolName.size, 32))
        chainingKey = handshakeHash.copyOf()
        if (prologue.isNotEmpty()) mixHash(prologue)
        // Pre-message `<- s`: BOTH roles hash the responder's static public key into
        // `h` (and not into `ck`). clatterjs does this for the initiator from
        // `config.rs` and for the responder from its own `config.s`.
        mixHash(if (initiator) remotePublicKey else localPublic)
    }

    val hasWriteTurn: Boolean
        get() = !destroyed && when {
            initiator -> step == 0
            else -> step == 1
        }

    val hasReadTurn: Boolean
        get() = !destroyed && when {
            initiator -> step == 1
            else -> step == 0
        }

    val isComplete: Boolean get() = step == 2

    fun writeMessage(payload: ByteArray = EMPTY): ByteArray {
        assertLive()
        if (initiator) {
            check(step == 0) { "message 1 already written" }
            return writeMessageOne(payload)
        }
        check(step == 1) { "message 1 has not been read yet" }
        return writeMessageTwo(payload)
    }

    fun readMessage(message: ByteArray): ByteArray {
        assertLive()
        if (initiator) {
            check(step == 1) { "message 1 has not been written yet" }
            return readMessageTwo(message)
        }
        check(step == 0) { "message 1 already read" }
        return readMessageOne(message)
    }

    fun split(): TransportCiphers {
        check(isComplete) { "handshake is not complete" }
        val keys = Codec.hkdfSha256(EMPTY, chainingKey, EMPTY, 64)
        val first = keys.copyOfRange(0, 32)
        val second = keys.copyOfRange(32, 64)
        return if (initiator) {
            TransportCiphers(send = TransportCipher(first), receive = TransportCipher(second))
        } else {
            TransportCiphers(send = TransportCipher(second), receive = TransportCipher(first))
        }
    }

    fun destroy() {
        destroyed = true
        localPrivate.fill(0)
        expectedRemoteStatic.fill(0)
        localEphemeralPrivate?.fill(0)
        cipherKey?.fill(0)
    }

    // region handshake messages

    private fun writeMessageOne(payload: ByteArray): ByteArray {
        val out = mutableListOf<ByteArray>()
        val ephemeral = generateEphemeral()
        localEphemeralPrivate = ephemeral.privateKey
        out += ephemeral.publicKey
        mixHash(ephemeral.publicKey)
        mixKey(X25519.scalarMultiply(ephemeral.privateKey, remotePublicKey))
        out += encryptAndHash(localPublic)
        mixKey(X25519.scalarMultiply(localPrivate, remotePublicKey))
        out += encryptAndHash(payload)
        step = 1
        return out.concat()
    }

    private fun readMessageOne(message: ByteArray): ByteArray {
        var cursor = 0
        val remoteEphemeralKey = chunk(message, cursor, 32); cursor += 32
        remoteEphemeralPublic = remoteEphemeralKey
        mixHash(remoteEphemeralKey)
        mixKey(X25519.scalarMultiply(localPrivate, remoteEphemeralKey))
        val remoteStatic = decryptAndHash(message, cursor, 48); cursor += 48
        require(remoteStatic.size == 32) { "invalid static key size" }
        if (!Codec.constantTimeEquals(remoteStatic, expectedRemoteStatic)) {
            throw NoiseSessionException("PEER_IDENTITY_MISMATCH", "The Noise peer static key does not match local trust.")
        }
        mixKey(X25519.scalarMultiply(localPrivate, remoteStatic))
        val payload = decryptAndHash(message, cursor, message.size - cursor)
        step = 1
        return payload
    }

    private fun writeMessageTwo(payload: ByteArray): ByteArray {
        val out = mutableListOf<ByteArray>()
        val remoteEphemeral = requireNotNull(remoteEphemeralPublic) { "message 1 was not read" }
        val ephemeral = generateEphemeral()
        localEphemeralPrivate = ephemeral.privateKey
        out += ephemeral.publicKey
        mixHash(ephemeral.publicKey)
        mixKey(X25519.scalarMultiply(ephemeral.privateKey, remoteEphemeral))
        // `se` = initiator static x responder ephemeral.
        mixKey(X25519.scalarMultiply(ephemeral.privateKey, expectedRemoteStatic))
        out += encryptAndHash(payload)
        step = 2
        return out.concat()
    }

    private fun readMessageTwo(message: ByteArray): ByteArray {
        val localEphemeral = requireNotNull(localEphemeralPrivate) { "message 1 was not written" }
        var cursor = 0
        val remoteEphemeralKey = chunk(message, cursor, 32); cursor += 32
        remoteEphemeralPublic = remoteEphemeralKey
        mixHash(remoteEphemeralKey)
        mixKey(X25519.scalarMultiply(localEphemeral, remoteEphemeralKey))
        // `se` = initiator static x responder ephemeral.
        mixKey(X25519.scalarMultiply(localPrivate, remoteEphemeralKey))
        val payload = decryptAndHash(message, cursor, message.size - cursor)
        step = 2
        return payload
    }

    // endregion

    private fun generateEphemeral(): KeyPair {
        val privateKey = ephemeralPrivateKeyOverride?.takeIf { !ephemeralOverrideUsed }
            ?: X25519.randomPrivateKey()
        ephemeralOverrideUsed = true
        return KeyPair(privateKey, X25519.publicFromPrivate(privateKey))
    }

    private fun mixHash(data: ByteArray) {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(handshakeHash)
        digest.update(data)
        handshakeHash = digest.digest()
    }

    private fun mixKey(ikm: ByteArray) {
        val derived = Codec.hkdfSha256(ikm, chainingKey, EMPTY, 64)
        chainingKey = derived.copyOfRange(0, 32)
        cipherKey = derived.copyOfRange(32, 64)
        nonce = 0
    }

    private fun encryptAndHash(plaintext: ByteArray): ByteArray {
        val key = cipherKey ?: run {
            mixHash(plaintext)
            return plaintext
        }
        val ciphertext = ChaChaPoly.encrypt(key, ChaChaPoly.nonce(nonce), handshakeHash, plaintext)
        nonce += 1
        mixHash(ciphertext)
        return ciphertext
    }

    private fun decryptAndHash(message: ByteArray, offset: Int, length: Int): ByteArray {
        val data = chunk(message, offset, length)
        val key = cipherKey ?: run {
            mixHash(data)
            return data
        }
        val plaintext = ChaChaPoly.decrypt(key, ChaChaPoly.nonce(nonce), handshakeHash, data)
        nonce += 1
        mixHash(data)
        return plaintext
    }

    private fun chunk(source: ByteArray, offset: Int, length: Int): ByteArray {
        require(length >= 0 && offset >= 0 && offset + length <= source.size) { "handshake message is truncated" }
        return source.copyOfRange(offset, offset + length)
    }

    private fun assertLive() {
        check(!destroyed) { "the Noise session is closed" }
    }

    class KeyPair(val privateKey: ByteArray, val publicKey: ByteArray)

    class TransportCiphers(val send: TransportCipher, val receive: TransportCipher)

    /** Noise CipherState: 64-bit little-endian nonce with per-message associated data. */
    class TransportCipher(private var key: ByteArray) {
        private var nonce: Long = 0
        private var closed = false

        val sendingCounter: Long get() = nonce

        fun encrypt(plaintext: ByteArray, associatedData: ByteArray = EMPTY): ByteArray {
            check(!closed) { "cipher state is closed" }
            val ciphertext = ChaChaPoly.encrypt(key, ChaChaPoly.nonce(nonce), associatedData, plaintext)
            nonce += 1
            return ciphertext
        }

        fun decrypt(ciphertext: ByteArray, associatedData: ByteArray = EMPTY): ByteArray {
            check(!closed) { "cipher state is closed" }
            val plaintext = ChaChaPoly.decrypt(key, ChaChaPoly.nonce(nonce), associatedData, ciphertext)
            nonce += 1
            return plaintext
        }

        fun destroy() {
            closed = true
            key.fill(0)
        }
    }

    companion object {
        const val PROTOCOL_NAME = "Noise_IK_25519_ChaChaPoly_SHA256"
        val EMPTY = ByteArray(0)

        /**
         * Canonical prologue, identical to `createNoisePrologue` in
         * `ds-harness-remote/packages/crypto/src/noise.ts`.
         */
        fun prologue(connectionId: String, hostDeviceId: String, clientDeviceId: String): ByteArray {
            for ((label, value) in listOf("connection" to connectionId, "host" to hostDeviceId, "client" to clientDeviceId)) {
                require(value.isNotEmpty() && !value.contains('\u0000')) { "$label is not safe for a Noise prologue" }
            }
            return Codec.utf8("DSH-REMOTE\u0000v=1\u0000connection=$connectionId\u0000host=$hostDeviceId\u0000client=$clientDeviceId")
        }
    }
}

class NoiseSessionException(val code: String, message: String) : Exception(message)

internal fun List<ByteArray>.concat(): ByteArray {
    var total = 0
    for (part in this) total += part.size
    val out = ByteArray(total)
    var offset = 0
    for (part in this) {
        part.copyInto(out, offset)
        offset += part.size
    }
    return out
}
