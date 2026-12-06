package com.kuinone.dsh.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** Reproduces `fixtures/pairing/v1/proof.json` exactly; the server compares these byte for byte. */
class PairingProofTest {

    private val fixture: JsonObject = Json.parseToJsonElement(
        javaClass.classLoader!!.getResource("fixtures/pairing/proof.json")!!.readText(Charsets.UTF_8),
    ).jsonObject

    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content
    private fun b64(text: String): ByteArray = Codec.b64uDecode(text, "fixture")

    @Test
    fun `proof keys and signatures match the published vectors`() {
        val sessionId = fixture.str("sessionId")
        val devicePrivate = b64(fixture.str("devicePrivateKey"))
        val devicePublic = b64(fixture.str("devicePublicKey"))
        val serverPrivate = b64(fixture.str("serverPrivateKey"))
        val serverPublic = b64(fixture.str("serverPublicKey"))

        assertEquals("device public key", Codec.b64u(devicePublic), fixture.str("devicePublicKey"))
        assertEquals(
            "device public derives",
            fixture.str("devicePublicKey"),
            Codec.b64u(X25519.publicFromPrivate(devicePrivate)),
        )
        assertEquals(
            "server public derives",
            fixture.str("serverPublicKey"),
            Codec.b64u(X25519.publicFromPrivate(serverPrivate)),
        )

        val vectors = fixture.getValue("vectors") as JsonArray
        var checked = 0
        for (element in vectors) {
            val vector = element.jsonObject
            val side = vector.str("side")
            if (side != "mobile") continue
            val path = vector.str("path")
            val body = Codec.utf8(vector.str("body"))

            val key = PairingProof.proofKey(devicePrivate, serverPublic, sessionId)
            assertEquals("proofKey for $path", vector.str("proofKey"), Codec.b64u(key))
            assertEquals("message for $path", vector.str("message"), PairingProof.message("POST", path, body))
            assertEquals("proof for $path", vector.str("proof"), PairingProof.proof(key, "POST", path, body))
            checked++
        }
        assertEquals("mobile vectors", 1, checked)
    }
}
