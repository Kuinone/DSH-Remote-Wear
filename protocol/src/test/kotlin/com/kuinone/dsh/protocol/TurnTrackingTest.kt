package com.kuinone.dsh.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnTrackingTest {

    private var now = 1_000_000L

    private fun reducer() = ChatReducer(clock = { now })

    private fun event(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject

    private fun frame(event: JsonObject) = event(
        """{"type":"event","event":${event.toString()}}""",
    )

    private fun start(turn: Int) = frame(
        event("""{"type":"turn/start","seq":1,"turn":$turn,"data":{}}"""),
    )

    private fun end(turn: Int, kind: String) = frame(
        event("""{"type":"turn/end","seq":9,"turn":$turn,"data":{"reason":{"kind":"$kind"}}}"""),
    )

    private fun toolCall(turn: Int, callId: String, path: String) = frame(
        event(
            """{"type":"tool/call","seq":3,"turn":$turn,"data":{"toolName":"write","callId":"$callId",
               "arguments":{"path":"$path","content":"x"}}}""",
        ),
    )

    @Test
    fun countsToolCallsAndArtifacts() {
        val reducer = reducer()
        reducer.applyFrame(start(0))
        reducer.applyFrame(toolCall(0, "c1", "docs/a.md"))
        reducer.applyFrame(toolCall(0, "c2", "src/B.kt"))
        val turn = reducer.turn(0)!!
        assertEquals(2, turn.toolCalls)
        assertEquals(setOf("docs/a.md", "src/B.kt"), turn.artifacts)
        assertNull(turn.endedAt)
    }

    @Test
    fun recordsElapsedTimeAndStatus() {
        val reducer = reducer()
        reducer.applyFrame(start(0))
        now += 4_000
        reducer.applyFrame(end(0, "completed"))
        val turn = reducer.turn(0)!!
        assertEquals(4_000L, turn.elapsedMs)
        assertEquals(ChatReducer.TurnStatus.COMPLETED, turn.status)
    }

    @Test
    fun mapsStopAndFailure() {
        val reducer = reducer()
        reducer.applyFrame(start(1))
        reducer.applyFrame(end(1, "aborted"))
        reducer.applyFrame(start(2))
        reducer.applyFrame(end(2, "failed"))
        assertEquals(ChatReducer.TurnStatus.STOPPED, reducer.turn(1)!!.status)
        assertEquals(ChatReducer.TurnStatus.FAILED, reducer.turn(2)!!.status)
    }

    @Test
    fun tagsRowsWithTheirTurn() {
        val reducer = reducer()
        reducer.applyFrame(start(0))
        reducer.applyFrame(
            event(
                """{"type":"event","event":{"type":"assistant/message","seq":4,"turn":0,
                   "data":{"message":{"content":[{"type":"text","text":"done"}]}}}}""",
            ),
        )
        assertEquals(1, reducer.rows.size)
        assertEquals(0, reducer.rows.single().turn)
    }

    @Test
    fun clearForgetsTurns() {
        val reducer = reducer()
        reducer.applyFrame(start(0))
        assertTrue(reducer.turns.isNotEmpty())
        reducer.clear()
        assertTrue(reducer.turns.isEmpty())
    }
}
