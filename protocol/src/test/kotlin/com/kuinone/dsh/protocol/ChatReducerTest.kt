package com.kuinone.dsh.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Event folding rules taken from `packages/app-core/src/state/event-reducer.ts`. */
class ChatReducerTest {

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun event(
        type: String,
        seq: Long,
        data: String = "{}",
    ): JsonObject = json("""{"type":"event","event":{"type":"$type","seq":$seq,"data":$data}}""")

    @Test
    fun `snapshot keeps human messages and drops injected context`() {
        val reducer = ChatReducer()
        reducer.applyFrame(
            json(
                """
                {"type":"snapshot","cursor":4,"header":{"title":"整理文档"},"records":[
                  {"type":"event","event":{"type":"user/message","seq":1,"data":{"message":{"id":"u1","source":{"kind":"user"},"content":[{"type":"text","text":"帮我改文档"}]}}}},
                  {"type":"event","event":{"type":"user/message","seq":2,"data":{"message":{"id":"u2","source":{"kind":"plugin"},"content":[{"type":"text","text":"<context>内部提示</context>"}]}}}},
                  {"type":"event","event":{"type":"assistant/message","seq":3,"data":{"message":{"id":"a1","content":[{"type":"reasoning","text":"先看现状"},{"type":"text","text":"好的"}]}}}}
                ]}
                """.trimIndent(),
            ),
        )
        assertEquals("整理文档", reducer.title)
        assertEquals(4L, reducer.cursor)
        assertEquals(2, reducer.rows.size)
        assertEquals(ChatReducer.Role.USER, reducer.rows[0].role)
        assertEquals("帮我改文档", reducer.rows[0].text)
        assertEquals(ChatReducer.Role.ASSISTANT, reducer.rows[1].role)
        assertEquals("好的", reducer.rows[1].text)
        assertEquals("先看现状", reducer.rows[1].reasoning)
    }

    @Test
    fun `streaming deltas build one row that the final message replaces`() {
        val reducer = ChatReducer()
        reducer.applyFrame(event("turn/start", 1))
        assertTrue(reducer.running)
        reducer.applyFrame(event("assistant/chunk", 2, """{"turn":1,"step":1,"chunk":{"type":"reasoning-delta","text":"想想"}}"""))
        reducer.applyFrame(event("assistant/chunk", 3, """{"turn":1,"step":1,"chunk":{"type":"text-delta","text":"稍"}}"""))
        reducer.applyFrame(event("assistant/chunk", 4, """{"turn":1,"step":1,"chunk":{"type":"text-delta","text":"等"}}"""))
        assertEquals(1, reducer.rows.size)
        assertEquals("稍等", reducer.rows[0].text)
        assertTrue(reducer.rows[0].streaming)

        reducer.applyFrame(
            event(
                "assistant/message",
                5,
                """{"turn":1,"step":1,"message":{"id":"a9","content":[{"type":"text","text":"稍等一下"}]}}""",
            ),
        )
        assertEquals(1, reducer.rows.size)
        assertEquals("a9", reducer.rows[0].id)
        assertEquals("稍等一下", reducer.rows[0].text)
        assertFalse(reducer.rows[0].streaming)

        reducer.applyFrame(event("turn/end", 6, """{"reason":{"kind":"completed"}}"""))
        assertFalse(reducer.running)
        assertEquals(1, reducer.rows.size)
    }

    @Test
    fun `failed turn with nothing to show explains itself`() {
        val reducer = ChatReducer()
        reducer.applyFrame(event("turn/start", 1))
        reducer.applyFrame(event("turn/end", 2, """{"reason":{"kind":"failed"},"detail":{"message":"provider 502"}}"""))
        assertEquals(1, reducer.rows.size)
        assertTrue(reducer.rows[0].failed)
        assertTrue(reducer.rows[0].text.contains("provider 502"))
    }

    @Test
    fun `tool calls pair with their results`() {
        val reducer = ChatReducer()
        reducer.applyFrame(event("tool/call", 1, """{"toolName":"shell","callId":"c1","arguments":{"command":"ls"}}"""))
        assertEquals(ChatReducer.Role.TOOL, reducer.rows[0].role)
        assertEquals("shell", reducer.rows[0].toolName)
        reducer.applyFrame(event("tool/result", 2, """{"callId":"c1","error":{"message":"boom"}}"""))
        assertTrue(reducer.rows[0].failed)
        assertEquals(1, reducer.rows.size)
    }

    @Test
    fun `older pages prepend without duplicating`() {
        val reducer = ChatReducer()
        reducer.applyFrame(event("user/message", 10, """{"message":{"id":"u10","source":{"kind":"user"},"content":[{"type":"text","text":"最新的"}]}}"""))
        reducer.applyFrame(
            json(
                """
                {"type":"page","hasMore":false,"records":[
                  {"type":"event","event":{"type":"user/message","seq":1,"data":{"message":{"id":"u1","source":{"kind":"user"},"content":[{"type":"text","text":"最早的"}]}}}},
                  {"type":"event","event":{"type":"user/message","seq":10,"data":{"message":{"id":"u10","source":{"kind":"user"},"content":[{"type":"text","text":"最新的"}]}}}}
                ]}
                """.trimIndent(),
            ),
        )
        assertEquals(2, reducer.rows.size)
        assertEquals("最早的", reducer.rows[0].text)
        assertEquals("最新的", reducer.rows[1].text)
        assertFalse(reducer.hasMore)
    }

    @Test
    fun `empty deltas and control characters never create rows`() {
        val reducer = ChatReducer()
        reducer.applyFrame(event("assistant/chunk", 1, """{"turn":1,"step":1,"chunk":{"type":"text-delta","text":"   "}}"""))
        reducer.applyFrame(event("assistant/chunk", 2, """{"turn":1,"step":2,"chunk":{"type":"text-delta","text":"\u0000"}}"""))
        assertTrue(reducer.rows.isEmpty())
        assertNull(reducer.approval)
    }
}
