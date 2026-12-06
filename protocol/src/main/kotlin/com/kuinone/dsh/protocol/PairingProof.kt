package com.kuinone.dsh.protocol

/**
 * `device-pairing-v1` proof material (see `docs/device-pairing-v1.md`).
 *
 * The watch proves it holds the private half of the identity key it is registering, without ever
 * sending that key: the shared secret is turned into a per-session key, and each request is signed
 * together with its exact path and the hash of its body bytes.
 */
object PairingProof {

    const val MOBILE_INFO = "dsh-pairing-v1/mobile"
    const val HOST_INFO = "dsh-pairing-v1/host"

    /** HKDF-SHA256 over the X25519 shared secret, salted with the pairing session id. */
    fun proofKey(
        devicePrivateKey: ByteArray,
        serverPublicKey: ByteArray,
        sessionId: String,
        info: String = MOBILE_INFO,
    ): ByteArray {
        val shared = X25519.scalarMultiply(devicePrivateKey, serverPublicKey)
        return Codec.hkdfSha256(shared, Codec.utf8(sessionId), Codec.utf8(info), 32)
    }

    /** `METHOD\npath\nlowercase-hex(sha256(body))` — the byte string that gets signed. */
    fun message(method: String, path: String, body: ByteArray): String {
        val hash = Codec.sha256(body).joinToString("") { b -> "%02x".format(b.toInt() and 0xff) }
        return "${method.uppercase()}\n$path\n$hash"
    }

    /** Unpadded base64url of HMAC-SHA256(proofKey, message). */
    fun proof(key: ByteArray, method: String, path: String, body: ByteArray): String =
        Codec.b64u(Codec.hmacSha256(key, Codec.utf8(message(method, path, body))))
}
