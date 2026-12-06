package com.kuinone.dsh.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Byte-exact interoperability with `ds-harness-remote/fixtures/crypto/v1/noise-ik.json`.
 * If this test passes, the watch speaks the same Noise handshake as the host.
 */
class NoiseIkVectorTest {

    private val fixture: JsonObject = Json.parseToJsonElement(
        javaClass.classLoader!!.getResource("fixtures/noise-ik.json")!!.readText(Charsets.UTF_8),
    ).jsonObject

    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content
    private fun JsonObject.obj(key: String): JsonObject = getValue(key).jsonObject

    private fun b64(text: String): ByteArray = Codec.b64uDecode(text, "fixture")

    @Test
    fun `handshake and transport match the published vectors`() {
        for (vectorElement in fixture.getValue("vectors").let { it as kotlinx.serialization.json.JsonArray }) {
            val vector = vectorElement.jsonObject
            val staticKeys = vector.obj("staticKeys")
            val initiatorKeys = staticKeys.obj("initiator")
            val responderKeys = staticKeys.obj("responder")
            val ephemerals = vector.obj("ephemeralPrivateKeys")
            val prologueFixture = vector.obj("prologue")
            val prologue = NoiseIkHandshake.prologue(
                prologueFixture.str("connectionId"),
                prologueFixture.str("hostDeviceId"),
                prologueFixture.str("clientDeviceId"),
            )
            assertArrayEquals(
                "prologue bytes",
                b64(prologueFixture.str("bytes")),
                prologue,
            )

            val handshake = vector.obj("handshake")
            val message1 = handshake.obj("message1")
            val message2 = handshake.obj("message2")

            val initiator = NoiseIkHandshake(
                initiator = true,
                localPrivateKey = b64(initiatorKeys.str("privateKey")),
                localPublicKey = b64(initiatorKeys.str("publicKey")),
                remotePublicKey = b64(responderKeys.str("publicKey")),
                prologue = prologue,
                ephemeralPrivateKeyOverride = b64(ephemerals.str("initiator")),
            )
            val responder = NoiseIkHandshake(
                initiator = false,
                localPrivateKey = b64(responderKeys.str("privateKey")),
                localPublicKey = b64(responderKeys.str("publicKey")),
                remotePublicKey = b64(initiatorKeys.str("publicKey")),
                prologue = prologue,
                ephemeralPrivateKeyOverride = b64(ephemerals.str("responder")),
            )

            val payload1 = b64(message1.str("payload"))
            val written1 = initiator.writeMessage(payload1)
            assertArrayEquals("handshake message1", b64(message1.str("message")), written1)

            val read1 = responder.readMessage(written1)
            assertArrayEquals("message1 payload", payload1, read1)

            val payload2 = b64(message2.str("payload"))
            val written2 = responder.writeMessage(payload2)
            assertArrayEquals("handshake message2", b64(message2.str("message")), written2)
            assertArrayEquals("message2 payload", payload2, initiator.readMessage(written2))

            assertEquals(true, initiator.isComplete)
            assertEquals(true, responder.isComplete)

            val initiatorCiphers = initiator.split()
            val responderCiphers = responder.split()

            val transport = vector.getValue("transport") as kotlinx.serialization.json.JsonArray
            for (entryElement in transport) {
                val entry = entryElement.jsonObject
                val plaintext = b64(entry.str("plaintext"))
                val expectedCiphertext = b64(entry.str("ciphertext"))
                val actual: ByteArray = when (entry.str("sender")) {
                    "initiator" -> {
                        val ciphertext = initiatorCiphers.send.encrypt(plaintext)
                        assertArrayEquals("initiator transport", expectedCiphertext, ciphertext)
                        assertArrayEquals("responder decrypts", plaintext, responderCiphers.receive.decrypt(ciphertext))
                        ciphertext
                    }
                    "responder" -> {
                        val ciphertext = responderCiphers.send.encrypt(plaintext)
                        assertArrayEquals("responder transport", expectedCiphertext, ciphertext)
                        assertArrayEquals("initiator decrypts", plaintext, initiatorCiphers.receive.decrypt(ciphertext))
                        ciphertext
                    }
                    else -> error("unknown sender")
                }
                assertEquals(true, actual.isNotEmpty())
            }
        }
    }
}
