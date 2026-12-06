package com.kuinone.dsh.protocol

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

/** Request/response correlation and error mapping over the encrypted link. */
class RpcChannelTest {

    private val sent = ArrayList<String>()

    private fun channel(): RpcChannel = RpcChannel(send = { sent += String(it, Charsets.UTF_8) })

    private fun lastRequest(): JsonObject = Json.parseToJsonElement(sent.last()).jsonObject

    private fun requestId(): String =
        lastRequest().getValue("id").jsonPrimitive.content

    @Test
    fun `responses resolve the matching call`() = runBlocking {
        val rpc = channel()
        val deferred = async { rpc.call("harness.transport.describe", null) }
        withTimeout(2_000) {
            while (sent.isEmpty()) delay(5)
        }
        val id = requestId()
        assertEquals("rpc.request", lastRequest().getValue("type").jsonPrimitive.content)
        rpc.feed(
            """
            {"v":1,"id":"x","type":"rpc.response","timestamp":1,"payload":{"requestId":"$id","result":{"ok":true}}}
            """.trimIndent().toByteArray(),
        )
        assertEquals("{\"ok\":true}", deferred.await().toString())
    }

    @Test
    fun `errors become rpc failures`() = runBlocking {
        val rpc = channel()
        val deferred = async { runCatching { rpc.call("harness.remote.call", null) } }
        withTimeout(2_000) {
            while (sent.isEmpty()) delay(5)
        }
        rpc.feed(
            """
            {"v":1,"id":"x","type":"rpc.error","timestamp":1,"payload":{"requestId":"${requestId()}","code":"AUTH_REQUIRED","message":"登录已失效","retryable":false}}
            """.trimIndent().toByteArray(),
        )
        val failure = deferred.await().exceptionOrNull()
        assertTrue(failure is RpcFailure)
        assertEquals("AUTH_REQUIRED", (failure as RpcFailure).code)
        assertEquals("登录已失效", failure.message)
    }

    @Test
    fun `events reach listeners`() {
        val rpc = channel()
        val seen = ArrayList<String>()
        rpc.onEvent { event -> seen += event.getValue("event").jsonPrimitive.content }
        rpc.feed(
            """
            {"v":1,"id":"e","type":"event","timestamp":1,"payload":{"event":"harness.remote.frame","data":{"streamId":"s1"}}}
            """.trimIndent().toByteArray(),
        )
        assertEquals(listOf("harness.remote.frame"), seen)
    }

    @Test
    fun `malformed frames surface as wire failures`() {
        val rpc = channel()
        assertThrows(WireFormatException::class.java) { rpc.feed("{".toByteArray()) }
        assertThrows(WireFormatException::class.java) { rpc.feed("[1,2]".toByteArray()) }
    }
}
