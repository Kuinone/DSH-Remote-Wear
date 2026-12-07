package com.kuinone.dsh.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Folds `session/follow` frames into a flat transcript that a 400px round screen can render.
 *
 * Mirrors the reference reducer (`packages/app-core/src/state/event-reducer.ts`) for the parts the
 * watch shows: human user messages, assistant text and reasoning, streaming deltas, tool activity and
 * turn boundaries. Context rows (system/developer/plugin-injected `user/message`) are dropped, since
 * they are noise on a watch.
 */
class ChatReducer(private val clock: () -> Long = System::currentTimeMillis) {

    private companion object {
        /** `"path": "src/app.kt"` / `path=src/app.kt` inside tool arguments. */
        val PATH_LIKE = Regex("(?:\\\"path\\\"\\s*:\\s*\\\"|path=)([^\"\\s,}]{3,200})")

        /** JSON keys whose string value is a file the turn produced or edited. */
        val ARTIFACT_KEYS = listOf("path", "file", "filename", "target", "uri", "notebook")
    }

    enum class Role { USER, ASSISTANT, SYSTEM, TOOL }

    enum class TurnStatus { RUNNING, COMPLETED, STOPPED, FAILED }

    /**
     * One 回合 (turn): what the watch needs to summarise a finished exchange without keeping every
     * tool call visible, and to show elapsed time while it is still running.
     */
    data class Turn(
        val index: Int,
        val startedAt: Long,
        val endedAt: Long? = null,
        val status: TurnStatus = TurnStatus.RUNNING,
        val toolCalls: Int = 0,
        /** Files the turn touched, derived from tool arguments — the closest thing to an artifact card. */
        val artifacts: Set<String> = emptySet(),
        val usage: Usage = Usage(),
    ) {
        val elapsedMs: Long get() = ((endedAt ?: startedAt) - startedAt).coerceAtLeast(0)
    }

    data class Row(
        val id: String,
        val role: Role,
        val text: String,
        val reasoning: String? = null,
        val streaming: Boolean = false,
        val failed: Boolean = false,
        val toolName: String? = null,
        /** Full tool arguments or result text: shown only when the row is expanded. */
        val detail: String? = null,
        val seq: Long = -1,
        /** Harness turn index, or -1 for rows that predate turn tracking (old history pages). */
        val turn: Int = -1,
    )

    /**
     * Token accounting for one turn, straight from the Host's `usage` chunk.
     *
     * `input` excludes cached prompt tokens (that is the native Harness contract), so the prompt
     * size of a step is `input + cacheRead + cacheWrite`.
     */
    data class Usage(
        val input: Long = 0,
        val output: Long = 0,
        val cacheRead: Long = 0,
        val cacheWrite: Long = 0,
        val reasoning: Long = 0,
    ) {
        val prompt: Long get() = input + cacheRead + cacheWrite
        val total: Long get() = prompt + output
        operator fun plus(other: Usage): Usage = Usage(
            input = input + other.input,
            output = output + other.output,
            cacheRead = cacheRead + other.cacheRead,
            cacheWrite = cacheWrite + other.cacheWrite,
            reasoning = reasoning + other.reasoning,
        )

        /** Share of prompt tokens served from cache; null when the Host reports no cache counters. */
        val cacheHit: Double?
            get() {
                val served = input + cacheRead
                if (served <= 0L || cacheRead <= 0L) return null
                return cacheRead.toDouble() / served.toDouble()
            }
    }

    data class Question(
        val id: String,
        val prompt: String,
        val options: List<String>,
        val multiSelect: Boolean,
    )

    data class Approval(
        val eventId: String,
        val agentId: String?,
        val toolName: String,
        val callId: String?,
        val reason: String?,
    )

    data class Asked(
        val eventId: String,
        val agentId: String?,
        val questions: List<Question>,
        val deadline: Long?,
    )

    var rows: List<Row> = emptyList()
        private set
    var running: Boolean = false
        private set
    var cursor: Long = 0
        private set
    var hasMore: Boolean = false
        private set
    var title: String? = null
        private set
    var approval: Approval? = null
        private set
    var asked: Asked? = null
        private set

    /** Cumulative usage for the whole session (sum over turns). */
    var usage: Usage = Usage()
        private set

    /** Prompt tokens of the most recent step: the best proxy for context occupancy. */
    var contextTokens: Long = 0

    /** Peak prompt observed in this session; the UI uses it as a context-window proxy. */
    var usageCeiling: Long = 0
        private set

    /** Number of rows when the current turn began; used to tell "failed with nothing to show". */
    private var rowsAtTurnStart = 0

    fun clear() {
        rows = emptyList()
        running = false
        cursor = 0
        hasMore = false
        title = null
        approval = null
        asked = null
        usage = Usage()
        usageCeiling = 0
        contextTokens = 0
        _turns.clear()
        _turnIndex.clear()
    }

    fun setApproval(value: Approval?) {
        approval = value
    }

    fun setAsked(value: Asked?) {
        asked = value
    }

    fun setRunning(value: Boolean) {
        running = value
        if (!value) rows = rows.map { if (it.streaming) it.copy(streaming = false) else it }
    }

    /** Applies one `session/follow` frame: either a `snapshot`, a bare `entry`, or a `page`. */
    /** Turn summaries keyed by Harness turn index, in arrival order. */
    val turns: Map<Int, Turn> get() = _turns.toMap()

    private val _turns = LinkedHashMap<Int, Turn>()

    /** Harness turn ids (`data.turn`) are strings or numbers; rows and turns use a dense index. */
    private val _turnIndex = LinkedHashMap<String, Int>()

    fun turn(index: Int): Turn? = _turns[index]

    fun applyFrame(frame: JsonObject) {
        when (frame.str("type")) {
            "snapshot" -> {
                cursor = frame.long("cursor") ?: 0
                title = frame.obj("header")?.str("title") ?: frame.str("title")
                rows = emptyList()
                frame.list("records").forEach { record ->
                    (record as? JsonObject)?.let { applyEvent(it.obj("event") ?: it) }
                }
                if (frame.obj("assistantStream") != null) running = true
            }
            "event" -> applyEvent(frame.obj("event") ?: frame)
            "page" -> {
                hasMore = frame.bool("hasMore") ?: false
                val older = ArrayList<Row>()
                frame.list("records").forEach { record ->
                    val entry = record as? JsonObject ?: return@forEach
                    val event = entry.obj("event") ?: return@forEach
                    val before = rows
                    rows = older
                    applyEvent(event)
                    older.clear()
                    older += rows
                    rows = before
                }
                val known = rows.mapTo(HashSet()) { it.id }
                rows = older.filter { it.id !in known } + rows
            }
            else -> Unit
        }
    }

    fun setHasMore(value: Boolean) {
        hasMore = value
    }

    private fun applyEvent(event: JsonObject) {
        val type = event.str("type") ?: return
        val data = event.obj("data") ?: JsonObject(emptyMap())
        val seq = event.long("seq") ?: -1L
        if (seq > cursor) cursor = seq
        val at = eventTime(event, data)
        val turnKey = data.keyOf("turn") ?: event.keyOf("turn")
        // Numeric turn ids keep their value (so turn 2 renders after turn 1); opaque ids get a
        // stable synthetic index above any plausible numeric id.
        val turnIndex = turnKey?.let { key ->
            key.toIntOrNull() ?: _turnIndex.getOrPut(key) { 1_000 + _turnIndex.size }
        } ?: -1
        val beforeIds = rows.mapTo(HashSet()) { it.id }
        when (type) {
            "turn/start" -> {
                running = true
                rowsAtTurnStart = rows.size
                if (turnIndex >= 0) {
                    val previous = _turns[turnIndex]
                    _turns[turnIndex] = Turn(
                        index = turnIndex,
                        startedAt = previous?.startedAt ?: at,
                        status = TurnStatus.RUNNING,
                    )
                }
            }
            "turn/end" -> {
                running = false
                if (turnIndex >= 0) {
                    val reason = turnReason(data)
                    val status = when (reason) {
                        "completed" -> TurnStatus.COMPLETED
                        "aborted", "interrupted" -> TurnStatus.STOPPED
                        else -> TurnStatus.FAILED
                    }
                    val existing = _turns[turnIndex]
                    val startedAt = existing?.startedAt ?: at
                    _turns[turnIndex] = (existing ?: Turn(turnIndex, startedAt)).copy(
                        startedAt = startedAt,
                        endedAt = at.coerceAtLeast(startedAt),
                        status = status,
                    )
                }
                rows = rows.map { if (it.streaming) it.copy(streaming = false) else it }
                val reason = turnReason(data)
                val failed = reason == "failed" || reason == "error" || reason == "interrupted"
                if (failed && rows.size <= rowsAtTurnStart) {
                    val detail = data.obj("detail")?.str("message") ?: data.str("detail")
                    val text = if (detail.isNullOrBlank()) "本轮未完成" else "本轮未完成：$detail"
                    rows = rows + Row("turn-failure:$seq", Role.SYSTEM, text, failed = true, seq = seq)
                }
            }
            "user/message" -> {
                if (!isHumanUser(data)) return
                val message = data.obj("message") ?: data
                val text = textOf(message) ?: return
                if (!visible(text)) return
                upsert(Row(message.str("id") ?: "user:$seq", Role.USER, text, seq = seq))
            }
            "assistant/message" -> {
                val message = data.obj("message") ?: data
                val text = textOf(message) ?: ""
                val reasoning = reasoningOf(message)
                val streamId = "stream:${stepKey(data)}"
                val streamed = rows.firstOrNull { it.id == streamId }
                val finalText = if (visible(text)) text else streamed?.text.orEmpty()
                val finalReasoning = if (visible(reasoning.orEmpty())) reasoning else streamed?.reasoning
                readUsage(data)?.let { next ->
                    usage = usage.plus(next)
                    contextTokens = next.prompt
                    if (next.prompt > usageCeiling) usageCeiling = next.prompt
                }
                if (streamed != null) rows = rows.filterNot { it.id == streamId }
                if (finalText.isBlank() && finalReasoning == null) return
                upsert(
                    Row(
                        id = message.str("id") ?: "assistant:$seq",
                        role = Role.ASSISTANT,
                        text = finalText,
                        reasoning = finalReasoning,
                        seq = seq,
                    ),
                )
            }
            "assistant/chunk" -> {
                val chunk = data.obj("chunk") ?: return
                val kind = chunk.str("type")
                if (kind != "text-delta" && kind != "reasoning-delta") return
                val delta = chunk.str("text") ?: return
                if (delta.isEmpty()) return
                val streamId = "stream:${stepKey(data)}"
                val index = rows.indexOfFirst { it.id == streamId }
                if (index < 0) {
                    if (!visible(delta)) return
                    rows = rows + Row(
                        id = streamId,
                        role = Role.ASSISTANT,
                        text = if (kind == "text-delta") delta else "",
                        reasoning = if (kind == "reasoning-delta") delta else null,
                        streaming = true,
                        seq = seq,
                    )
                } else {
                    val row = rows[index]
                    rows = rows.toMutableList().also {
                        it[index] = if (kind == "reasoning-delta") {
                            row.copy(reasoning = (row.reasoning ?: "") + delta, streaming = true)
                        } else {
                            row.copy(text = row.text + delta, streaming = true)
                        }
                    }
                }
            }
            "tool/call" -> {
                val name = data.str("toolName") ?: data.str("name") ?: return
                if (turnIndex >= 0) {
                    val arguments = data.obj("arguments")?.toString() ?: data.str("input") ?: data.str("args") ?: ""
                    val current = _turns[turnIndex] ?: Turn(turnIndex, at)
                    _turns[turnIndex] = current.copy(
                        toolCalls = current.toolCalls + 1,
                        artifacts = current.artifacts + artifactPaths(arguments),
                    )
                }
                val callId = data.str("callId") ?: data.str("id") ?: seq.toString()
                val arguments = data.obj("arguments")?.toString()
                    ?: data.str("input")
                    ?: data.str("args")
                upsert(
                    Row(
                        "tool:$callId",
                        Role.TOOL,
                        toolPreview(data),
                        toolName = name,
                        detail = clamp(arguments),
                        seq = seq,
                    ),
                )
            }
            "tool/result" -> {
                val callId = data.str("callId") ?: data.str("id") ?: seq.toString()
                val failed = data.obj("error") != null || data.bool("isError") == true
                val output = resultText(data)
                val index = rows.indexOfFirst { it.id == "tool:$callId" }
                if (index >= 0) {
                    rows = rows.toMutableList().also {
                        it[index] = it[index].copy(
                            failed = failed,
                            detail = clamp(it[index].detail ?: output),
                        )
                    }
                } else {
                    rows = rows + Row(
                        "tool:$callId",
                        Role.TOOL,
                        data.str("toolName") ?: "工具调用",
                        failed = failed,
                        seq = seq,
                    )
                }
            }
            "system/message", "developer/message" -> {
                val text = textOf(data.obj("message") ?: data) ?: return
                if (!visible(text)) return
                rows = rows + Row("sys:$seq", Role.SYSTEM, text, seq = seq)
            }
            else -> Unit
        }
        if (turnIndex >= 0) {
            rows = rows.map { row ->
                if (row.turn < 0 && row.id !in beforeIds) row.copy(turn = turnIndex) else row
            }
        }
    }

    /** Event wall-clock time: `event.time`, then `data.time`, then the injected clock. */
    private fun eventTime(event: JsonObject, data: JsonObject): Long {
        val fromEvent = event.long("time") ?: 0L
        val fromData = data.long("time") ?: 0L
        val at = maxOf(fromEvent, fromData)
        return if (at > 0) at else clock()
    }

    /**
     * File paths mentioned in tool arguments: the watch's stand-in for an artifact card.
     *
     * Arguments are usually JSON (`{"path": "src/App.kt"}`) but tools also emit `path=…` text, so both
     * shapes are scanned; values must look like a relative/absolute path with an extension.
     */
    private fun artifactPaths(arguments: String): Set<String> {
        if (arguments.isEmpty()) return emptySet()
        val found = LinkedHashSet<String>()
        for (match in PATH_LIKE.findAll(arguments)) {
            val path = match.groupValues[1]
            if (looksLikeArtifact(path)) found += path
        }
        runCatching {
            walk(Json.parseToJsonElement(arguments)) { key, value ->
                if (key != null && ARTIFACT_KEYS.any { key.contains(it) } && looksLikeArtifact(value)) {
                    found += value
                }
            }
        }
        return found
    }

    private fun looksLikeArtifact(path: String): Boolean {
        if (path.length !in 3..200) return false
        if (path.startsWith("http") || path.contains(' ')) return false
        val name = path.substringAfterLast('/')
        return name.contains('.') && name.substringAfterLast('.').length in 1..8
    }

    private fun walk(element: JsonElement, key: String? = null, visit: (String?, String) -> Unit) {
        when (element) {
            is JsonObject -> element.forEach { (k, v) -> walk(v, k, visit) }
            is JsonArray -> element.forEach { walk(it, key, visit) }
            is JsonPrimitive -> if (element.isString) visit(key, element.content)
        }
    }

    private fun upsert(row: Row) {
        val index = rows.indexOfFirst { it.id == row.id }
        rows = if (index >= 0) rows.toMutableList().also { it[index] = row } else rows + row
    }

    private fun turnReason(data: JsonObject): String =
        data.obj("reason")?.str("kind") ?: data.str("reason") ?: ""

    private fun stepKey(data: JsonObject): String = "${data.long("turn") ?: 0}:${data.long("step") ?: 0}"

    private fun isHumanUser(data: JsonObject): Boolean {
        val message = data.obj("message") ?: data
        return message.obj("source")?.str("kind") == "user"
    }

    private fun toolPreview(data: JsonObject): String {
        val text = data.obj("arguments")?.toString() ?: data.str("input") ?: ""
        return if (text.length > 140) text.take(140) + "…" else text
    }

    private fun reasoningOf(message: JsonObject): String? {
        val blocks = message.listOrNull("content")
        if (blocks != null) {
            val parts = blocks.mapNotNull { block ->
                val obj = block as? JsonObject ?: return@mapNotNull null
                if (obj.str("type") == "reasoning") obj.str("text") else null
            }
            if (parts.isNotEmpty()) return parts.joinToString("\n\n")
        }
        return message.str("reasoning")
    }

    private fun textOf(message: JsonObject): String? {
        val blocks = message.listOrNull("content")
        if (blocks != null) {
            val parts = blocks.mapNotNull { block ->
                val obj = block as? JsonObject ?: return@mapNotNull null
                when (obj.str("type")) {
                    "text" -> obj.str("text")
                    "image" -> "[图片]"
                    "tool-result" -> textOf(obj)
                    else -> null
                }
            }
            if (parts.isNotEmpty()) return parts.joinToString("\n\n")
        }
        return message.str("text")
    }

    /** Reads `usage` from the message envelope or from the last `usage` chunk in its stream. */
    private fun readUsage(data: JsonObject): Usage? {
        val direct = data.obj("usage")
        val fromStream = data.listOrNull("stream")
            ?.mapNotNull { (it as? JsonObject) }
            ?.lastOrNull { it.str("type") == "chunk" && it.obj("chunk")?.str("type") == "usage" }
            ?.obj("chunk")
            ?.obj("usage")
        val value = direct ?: fromStream ?: return null
        val input = value.long("inputTokens") ?: return null
        val output = value.long("outputTokens") ?: return null
        return Usage(
            input = input,
            output = output,
            cacheRead = value.long("cacheReadTokens") ?: 0L,
            cacheWrite = value.long("cacheWriteTokens") ?: 0L,
            reasoning = value.long("reasoningTokens") ?: 0L,
        )
    }

    /** Tool result text: `content[].type == "tool-result"` wraps the actual blocks. */
    private fun resultText(data: JsonObject): String? {
        val blocks = data.listOrNull("content") ?: return data.str("output")
        val parts = ArrayList<String>()
        blocks.forEach { block ->
            val obj = block as? JsonObject ?: return@forEach
            if (obj.str("type") == "tool-result") {
                textOf(obj)?.let { parts += it }
            } else {
                textOf(obj)?.let { parts += it }
            }
        }
        return parts.filter { it.isNotBlank() }.joinToString("\n").ifBlank { null }
    }

    private fun clamp(text: String?): String? {
        if (text == null) return null
        return if (text.length > 4_000) text.take(4_000) + "…" else text
    }

    private fun visible(text: String): Boolean = text.any { !it.isWhitespace() && !it.isISOControl() }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Turn ids arrive as strings or numbers; both normalise to one key. */
    private fun JsonObject.keyOf(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() && it != "null" }

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.list(key: String): List<JsonElement> = (this[key] as? JsonArray)?.toList().orEmpty()
    private fun JsonObject.listOrNull(key: String): List<JsonElement>? = (this[key] as? JsonArray)?.toList()
}
