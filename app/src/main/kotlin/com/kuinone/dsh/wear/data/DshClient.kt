package com.kuinone.dsh.wear.data

import com.kuinone.dsh.protocol.ChatReducer
import com.kuinone.dsh.protocol.Codec
import com.kuinone.dsh.protocol.HarnessGateway
import com.kuinone.dsh.protocol.RpcChannel
import com.kuinone.dsh.wear.service.RelayTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

data class SessionRow(
    val sessionId: String,
    val title: String,
    val updatedAt: Long,
    val running: Boolean,
    val cwd: String? = null,
    val preset: String? = null,
    val blank: Boolean = false,
    /** Set for conversations the Host spawned itself: subagents and side chats. */
    val parentSessionId: String? = null,
    val origin: String? = null,
    /** True when the Host never produced a title and the row shows a placeholder. */
    val untitled: Boolean = false,
) {
    val nested: Boolean get() = parentSessionId != null || origin == "subagent" || origin == "side"
}

/**
 * Sessions a human actually wants to see.
 *
 * The Host lists subagent and side conversations alongside real ones; on a 400 px screen they are
 * pure noise, so they are hidden unless the user opts in. Rows the Host never titled are hidden as
 * well — those are empty stubs created by tooling, not conversations.
 */
fun List<SessionRow>.visibleSessions(settings: WearSettings): List<SessionRow> =
    asSequence()
        .filter { settings.showNestedSessions || !it.nested }
        // Title-less sessions are the empty chats the desktop leaves behind; they are
        // never shown, not even while running (a real turn gives the host a title).
        .filter { !it.untitled }
        .sortedByDescending { it.updatedAt }
        .toList()

/** Empty sessions newer than this are still shown, so a just-opened chat does not vanish. */
private const val EMPTY_SESSION_GRACE_MS = 10 * 60 * 1000L

data class ModelOption(
    val provider: String,
    val model: String,
    val reasoningEffort: String?,
    /** Host display name for the model id, e.g. `快速` instead of `cn:fast-model`. */
    val label: String? = null,
    /** Host display name for the provider group. */
    val providerLabel: String? = null,
    /** Display name of the reasoning effort, when the model exposes a ladder. */
    val effortLabel: String? = null,
)

/**
 * A Host workspace: the unit the desktop app groups sessions under.
 *
 * `path` is the directory, `title` the user-facing name; when the Host has no title the folder name
 * is used so the watch never has to print a full path.
 */
data class Workspace(
    val id: String,
    val title: String,
    val path: String,
    val sessionIds: List<String>,
) {
    val label: String get() = title.ifBlank { path.substringAfterLast('/').ifBlank { path } }
}

/**
 * Owns the single Relay connection to the paired Host and every RPC the watch issues over it.
 */
class DshClient(
    private val scope: CoroutineScope,
    private val identity: IdentityStore,
    private val settings: SettingsStore,
    private val api: RemoteApi = RemoteApi(RemoteApi.DefaultClient),
) {
    enum class Phase { UNPAIRED, OFFLINE, CONNECTING, ONLINE, FAILED }

    data class Status(
        val phase: Phase = Phase.UNPAIRED,
        val message: String? = null,
        val hostName: String? = null,
        val serverUrl: String? = null,
        val connectedAt: Long = 0,
    )

    data class ChatState(
        val rows: List<ChatReducer.Row> = emptyList(),
        val running: Boolean = false,
        val loading: Boolean = true,
        val error: String? = null,
        val title: String? = null,
        val approval: ChatReducer.Approval? = null,
        val asked: ChatReducer.Asked? = null,
        val hasMore: Boolean = false,
        /** Largest prompt this session has produced: the best available "context window" stand-in. */
        val usageCeiling: Long = 0L,
        val sending: Boolean = false,
        val usage: ChatReducer.Usage = ChatReducer.Usage(),
        val contextTokens: Long = 0,
        val turns: Map<Int, ChatReducer.Turn> = emptyMap(),
    )

    private val http = RemoteApi.DefaultClient
    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _sessions = MutableStateFlow<List<SessionRow>>(emptyList())
    val sessions: StateFlow<List<SessionRow>> = _sessions.asStateFlow()

    private val _catalog = MutableStateFlow<List<ModelOption>>(emptyList())
    val catalog: StateFlow<List<ModelOption>> = _catalog.asStateFlow()

    private val _selectedModel = MutableStateFlow<ModelOption?>(null)
    val selectedModel: StateFlow<ModelOption?> = _selectedModel.asStateFlow()

    /**
     * Model and permission actually in force per session.
     *
     * Chat screens are recreated on every navigation, so anything held in `remember` would show the
     * default again on return. These live on the client instead, seeded from the Host's projections
     * and updated with whatever the Host confirms.
     */
    private val _sessionModel = MutableStateFlow<Map<String, ModelOption>>(emptyMap())
    val sessionModel: StateFlow<Map<String, ModelOption>> = _sessionModel.asStateFlow()

    private val _sessionPermission = MutableStateFlow<Map<String, String>>(emptyMap())
    val sessionPermission: StateFlow<Map<String, String>> = _sessionPermission.asStateFlow()

    private val _permissionOptions = MutableStateFlow<List<Pair<String, String>>>(emptyList())

    /** Host catalogue of permission presets as (value, name); empty when remote switching is unsupported. */
    val permissionOptions: StateFlow<List<Pair<String, String>>> = _permissionOptions.asStateFlow()

    fun modelFor(sessionId: String): ModelOption? = _sessionModel.value[sessionId]

    fun permissionFor(sessionId: String): String? = _sessionPermission.value[sessionId]

    private val _log = MutableStateFlow<List<String>>(emptyList())
    /** Recent wire-level events, newest last: the "why did it drop" trail on a tiny screen. */
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private fun note(text: String) {
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        _log.value = (_log.value + "$stamp $text").takeLast(120)
    }

    private val _devices = MutableStateFlow<List<RemoteDevice>>(emptyList())
    val devices: StateFlow<List<RemoteDevice>> = _devices.asStateFlow()

    private var transport: RelayTransport? = null
    private var rpc: RpcChannel? = null
    private var gateway: HarnessGateway? = null

    /** Test-only accessor: lets acceptance runs call a raw capability and print its reply. */
    internal fun debugGateway(): HarnessGateway? = gateway
    private var eventsJob: Job? = null
    private var eventsClientId: String? = null

    private val chats = ConcurrentHashMap<String, ChatSession>()

    init {
        val stored = identity.current()
        _status.value = Status(
            phase = if (stored.host != null && stored.credentials != null) Phase.OFFLINE else Phase.UNPAIRED,
            hostName = stored.host?.hostName,
            serverUrl = stored.serverUrl ?: IdentityStore.DEFAULT_SERVER,
        )
    }

    fun baseUrl(): String = identity.current().serverUrl ?: IdentityStore.DEFAULT_SERVER

    fun controlSocketUrl(): String {
        val base = baseUrl()
        val ws = when {
            base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
            base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
            else -> "wss://$base"
        }
        return "$ws/ws/v1/connect"
    }

    // ------------------------------------------------------------ connection

    fun connect() {
        manualDisconnect = false
        if (_status.value.phase == Phase.CONNECTING || _status.value.phase == Phase.ONLINE) return
        scope.launch { runConnect() }
    }

    /** Manual disconnect must not be undone by the auto-reconnect loop. */
    @Volatile
    private var manualDisconnect: Boolean = false

    private var monitorJob: Job? = null
    private var reconnectJob: Job? = null
    private var livenessJob: Job? = null
    private val connectMutex = Mutex()

    /**
     * Turns a dead socket into visible state, then brings it back on its own.
     *
     * Without this the UI kept showing "已连接" after the relay died (half-open socket or a server
     * side close), which is exactly the failure the user reported as "过一会自己断连".
     */
    private fun watchTransport(relay: RelayTransport) {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            relay.phase.collect { phase ->
                if (phase != RelayTransport.Phase.Closed) return@collect
                if (manualDisconnect) return@collect
                if (_status.value.phase != Phase.ONLINE && _status.value.phase != Phase.OFFLINE) return@collect
                note("断开：${relay.failure.value ?: "未知原因"}")
                _status.value = _status.value.copy(
                    phase = Phase.OFFLINE,
                    message = relay.failure.value ?: "连接已断开",
                    connectedAt = 0,
                )
                eventsJob?.cancel()
                eventsJob = null
                gateway = null
                rpc = null
                scheduleReconnect()
            }
        }
        livenessJob?.cancel()
        livenessJob = scope.launch {
            while (true) {
                delay(90_000)
                if (_status.value.phase != Phase.ONLINE) continue
                val live = transport?.alive ?: false
                val ok = live && runCatching { refreshSessions() }.isSuccess
                if (!ok) {
                    _status.value = _status.value.copy(
                        phase = Phase.OFFLINE,
                        message = "与电脑的连接已失效，正在重连",
                        connectedAt = 0,
                    )
                    transport?.close()
                }
            }
        }
    }

    private fun scheduleReconnect() {
        if (manualDisconnect) return
        if (!settings.current.autoReconnect) return
        if (identity.current().host == null) return
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            var wait = 5_000L
            while (!manualDisconnect && settings.current.autoReconnect && identity.current().host != null) {
                if (_status.value.phase == Phase.ONLINE) return@launch
                delay(wait)
                if (manualDisconnect) return@launch
                runCatching { runConnect() }
                if (_status.value.phase == Phase.ONLINE) return@launch
                wait = (wait * 2).coerceAtMost(60_000L)
            }
        }
    }

    private suspend fun runConnect() {
        connectMutex.withLock { connectInner() }
    }

    private suspend fun connectInner() {
        note("连接开始")
        val stored = identity.current()
        val host = stored.host
        if (host == null || stored.credentials == null) {
            _status.value = _status.value.copy(phase = Phase.UNPAIRED, message = "尚未配对电脑")
            return
        }
        _status.value = _status.value.copy(phase = Phase.CONNECTING, message = "正在连接 ${host.hostName}…")
        val creds = try {
            ensureCredentials()
        } catch (error: ApiException) {
            _status.value = _status.value.copy(phase = Phase.FAILED, message = error.message)
            return
        }
        if (creds == null) {
            _status.value = _status.value.copy(phase = Phase.UNPAIRED, message = "登录已过期，请重新配对")
            return
        }
        // An offline host can never complete connect.request; say so instead of failing later with a
        // protocol-level error the user cannot act on. `null` (presence unknown) still tries.
        if (runCatching { api.presence(baseUrl(), creds.accessToken, host.hostDeviceId) }.getOrNull() == false) {
            _status.value = _status.value.copy(
                phase = Phase.OFFLINE,
                message = "电脑“${host.hostName}”不在线：请在电脑上打开 DSH，并让 Remote 保持连接",
            )
            return
        }
        val device = identity.ensureIdentity()

        val relay = RelayTransport(
            client = http,
            scope = scope,
            url = controlSocketUrl(),
            deviceId = device.deviceId,
            accessToken = creds.accessToken,
            targetDeviceId = host.hostDeviceId,
            localPrivateKey = Codec.b64uDecode(device.privateKey, "privateKey"),
            localPublicKey = Codec.b64uDecode(device.publicKey, "publicKey"),
            hostPublicKey = Codec.b64uDecode(host.hostPublicKey, "hostPublicKey"),
        )
        val channel = RpcChannel(send = { relay.send(it) })
        transport = relay
        rpc = channel
        val gate = HarnessGateway(channel, scope)
        gateway = gate

        scope.launch {
            relay.messages.collect { bytes -> channel.feed(bytes) }
        }

        relay.connectAsync()
        val ready = relay.awaitReady()
        if (ready.isFailure) {
            val reason = relay.failure.value
                ?: ready.exceptionOrNull()?.message
                ?: "连接失败"
            note("连接失败：$reason")
            _status.value = _status.value.copy(phase = Phase.FAILED, message = reason)
            relay.close()
            return
        }
        note("已连接 ${host.hostName}")
        _status.value = _status.value.copy(
            phase = Phase.ONLINE,
            message = null,
            hostName = host.hostName,
            connectedAt = System.currentTimeMillis(),
        )
        runCatching { gate.describe() }
        watchTransport(relay)
        startEvents()
        refreshSessions()
        runCatching { loadCatalog() }
    }

    fun disconnect() {
        manualDisconnect = true
        reconnectJob?.cancel()
        monitorJob?.cancel()
        livenessJob?.cancel()
        reconnectJob = null
        monitorJob = null
        livenessJob = null
        eventsJob?.cancel()
        eventsJob = null
        chats.values.forEach { it.close() }
        chats.clear()
        transport?.close()
        transport = null
        rpc = null
        gateway = null
        _status.value = _status.value.copy(phase = Phase.OFFLINE, message = null, connectedAt = 0)
    }

    private suspend fun ensureCredentials(): StoredCredentials? {
        val stored = identity.current()
        val creds = stored.credentials ?: return null
        val now = System.currentTimeMillis()
        if (creds.accessTokenExpiresAt != 0L && creds.accessTokenExpiresAt <= now + 30_000) {
            if (creds.refreshToken.isNotEmpty() && creds.refreshTokenExpiresAt > now + 30_000) {
                val fresh = api.refresh(baseUrl(), creds.deviceId, creds.refreshToken)
                identity.setCredentials(fresh)
                return identity.current().credentials
            }
            return null
        }
        return creds
    }

    private fun startEvents() {
        val gate = gateway ?: return
        eventsJob?.cancel()
        eventsJob = scope.launch {
            runCatching {
                gate.open(EVENTS_ENDPOINT).collect { frame ->
                    val obj = frame as? JsonObject ?: return@collect
                    when (obj["type"]?.jsonString()) {
                        "ready" -> eventsClientId = obj["clientId"]?.jsonString()
                        "emit" -> handleEmit(obj)
                        "waterfall" -> handleWaterfall(obj)
                        "cancel" -> {
                            val eventId = obj["eventId"]?.jsonString() ?: return@collect
                            chats.values.forEach { it.clearPending(eventId) }
                        }
                    }
                }
            }
        }
    }

    private fun handleEmit(frame: JsonObject) {
        val event = frame["event"]?.jsonString() ?: return
        val args = (frame["args"] as? kotlinx.serialization.json.JsonArray)?.map { it } ?: return
        when (event) {
            "api-session/status" -> {
                val sessionId = args.getOrNull(0)?.jsonString() ?: return
                val running = (args.getOrNull(1) as? JsonPrimitive)?.content == "true"
                _sessions.value = _sessions.value.map {
                    if (it.sessionId == sessionId) it.copy(running = running) else it
                }
                chats[sessionId]?.onRunningChanged(running)
            }
            "api-session/activity" -> {
                val sessionId = args.getOrNull(0)?.jsonString() ?: return
                val at = (args.getOrNull(1) as? JsonPrimitive)?.content?.toLongOrNull() ?: System.currentTimeMillis()
                _sessions.value = _sessions.value.map {
                    if (it.sessionId == sessionId) it.copy(updatedAt = at) else it
                }
            }
            "api-session/added", "api-session/removed" -> refreshSessions()
            "api-session/error" -> Unit
        }
    }

    private fun handleWaterfall(frame: JsonObject) {
        val eventId = frame["eventId"]?.jsonString() ?: return
        val agentId = frame["agentId"]?.jsonString()
        val kind = frame["event"]?.jsonString() ?: return
        val request = frame["request"] as? JsonObject ?: JsonObject(emptyMap())
        when (kind) {
            "approval/request" -> {
                val approval = ChatReducer.Approval(
                    eventId = eventId,
                    agentId = agentId,
                    toolName = request.str("toolName") ?: "工具操作",
                    callId = request.str("callId"),
                    reason = request.str("reason"),
                )
                chats[agentId]?.onApproval(approval)
            }
            "user-questions/request" -> {
                val list = (request["questions"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { item ->
                    val obj = item as? JsonObject ?: return@mapNotNull null
                    ChatReducer.Question(
                        id = obj.str("id") ?: return@mapNotNull null,
                        prompt = obj.str("prompt") ?: obj.str("question") ?: "",
                        options = (obj["options"] as? kotlinx.serialization.json.JsonArray)
                            ?.mapNotNull { option ->
                                (option as? JsonPrimitive)?.content
                                    ?: (option as? JsonObject)?.str("label")
                            }
                            .orEmpty(),
                        multiSelect = ((obj["multiSelect"] ?: obj["multiple"]) as? JsonPrimitive)?.content == "true",
                    )
                }.orEmpty()
                if (list.isEmpty()) return
                chats[agentId]?.onAsked(
                    ChatReducer.Asked(
                        eventId = eventId,
                        agentId = agentId,
                        questions = list,
                        deadline = ((request["deadline"] ?: frame["deadline"]) as? JsonPrimitive)
                            ?.content?.toLongOrNull(),
                    ),
                )
            }
            "approval/resolved", "user-questions/resolved" ->
                chats[agentId]?.clearPending(eventId)
        }
    }

    // ---------------------------------------------------------------- sessions

    fun refreshSessions() {
        val gate = gateway ?: return
        scope.launch {
            runCatching { refreshWorkspaces() }
            runCatching {
                val result = gate.call("session/list", buildJsonObject { put("_request", buildJsonObject { }) })
                val raw = LinkedHashMap<String, JsonObject>()
                val items = ((result as? JsonObject)?.get("items")
                    as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { element ->
                    val obj = element as? JsonObject ?: return@mapNotNull null
                    obj.str("sessionId")?.let { raw[it] = obj }
                    val rawTitle = obj.str("title")
                        ?: obj.obj("projections")?.obj("values")?.str("title")
                    val cwd = obj.str("cwd")
                    val blankFlag = (obj["blank"] as? JsonPrimitive)?.content == "true"
                    val runningFlag = (obj["running"] as? JsonPrimitive)?.content == "true"
                    // Empty, idle sessions are Host leftovers (title stays null); they only add noise.
                    if (blankFlag && !runningFlag) return@mapNotNull null
                    SessionRow(
                        sessionId = obj.str("sessionId") ?: return@mapNotNull null,
                        title = rawTitle?.takeIf { it.isNotBlank() }
                            ?: fallbackTitle(cwd),
                        updatedAt = (obj["updatedAt"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0,
                        running = runningFlag,
                        cwd = cwd,
                        preset = obj.str("agentPreset"),
                        blank = blankFlag,
                        parentSessionId = obj.str("parentSessionId"),
                        origin = obj.str("origin"),
                        untitled = rawTitle.isNullOrBlank(),
                    )
                }.sortedByDescending { it.updatedAt }
                _sessions.value = items
                seedSessionSelections(raw)
            }
        }
    }

    /** A titled-looking stand-in for sessions the Host has not named yet. */
    private fun fallbackTitle(cwd: String?): String {
        val dir = cwd?.trimEnd('/', '\\')?.substringAfterLast('/')?.substringAfterLast('\\')
        return if (dir.isNullOrBlank()) "未命名会话" else dir
    }

    // ------------------------------------------------------------ workspace files

    data class FileEntry(val name: String, val path: String, val directory: Boolean, val bytes: Long?)

    data class FileText(val text: String, val offset: Long, val lines: Int, val eof: Boolean, val path: String)

    /**
     * Lists one directory of the session workspace.
     *
     * `workspaceFileScopeId` is the Host's wording for "resolve this path inside that session's
     * workspace"; the app-core client uses exactly this shape.
     */
    private val _archived = MutableStateFlow<Set<String>>(emptySet())
    val archived: StateFlow<Set<String>> = _archived.asStateFlow()

    private val _pinned = MutableStateFlow(settings.current.pinnedIds)
    val pinned: StateFlow<Set<String>> = _pinned.asStateFlow()

    /** Archive or restore one session. The Host answers with the full archived id list. */
    suspend fun setArchived(sessionId: String, archive: Boolean): Result<Unit> {
        val gate = gateway ?: return Result.failure(IllegalStateException("尚未连接到电脑"))
        return runCatching {
            val result = gate.call(
                if (archive) "workspace/archiveSession" else "workspace/unarchiveSession",
                buildJsonObject { put("request", buildJsonObject { put("sessionId", sessionId) }) },
            ) as? JsonObject
            val ids = jsonStrings(result?.obj("value") ?: result, "archivedSessionIds")
            _archived.value = if (ids.isEmpty()) {
                if (archive) _archived.value + sessionId else _archived.value - sessionId
            } else {
                ids.toSet()
            }
            note(if (archive) "已归档 $sessionId" else "已取消归档 $sessionId")
        }.onFailure { note((if (archive) "归档失败：" else "取消归档失败：") + (it.message ?: it.toString())) }
    }

    suspend fun setPinned(sessionId: String, pin: Boolean): Result<Unit> {
        val gate = gateway ?: return Result.failure(IllegalStateException("尚未连接到电脑"))
        return runCatching {
            val result = gate.call(
                if (pin) "workspace/pinSession" else "workspace/unpinSession",
                buildJsonObject { put("request", buildJsonObject { put("sessionId", sessionId) }) },
            ) as? JsonObject
            // `HarnessGateway.call` returns the RPC `value` payload itself; some Host builds wrap
            // it one level deeper, so both shapes are accepted before falling back to local state.
            val ids = jsonStrings((result?.obj("value") ?: result), "pinnedSessionIds")
            android.util.Log.i("DshWear", "pin=$pin $sessionId -> ${ids.size} pinned ${ids} raw=${result?.toString()?.take(240)}")
            _pinned.value = if (ids.isEmpty()) {
                if (pin) _pinned.value + sessionId else _pinned.value - sessionId
            } else {
                ids.toSet()
            }
            settings.update { it.copy(pinnedIds = _pinned.value) }
            note(if (pin) "已置顶 $sessionId" else "已取消置顶 $sessionId")
        }.onFailure { note((if (pin) "置顶失败：" else "取消置顶失败：") + (it.message ?: it.toString())) }
    }

    private fun jsonStrings(value: JsonObject?, key: String): List<String> =
        ((value?.get(key) as? kotlinx.serialization.json.JsonArray).orEmpty())
            .mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }

    /** Raw bytes for an image: the Host answers `workspaceFiles/readBytes` with base64. */
    suspend fun readBytes(sessionId: String, path: String): Result<ByteArray> {
        val gate = gateway ?: return Result.failure(IllegalStateException("尚未连接到电脑"))
        return runCatching {
            val result = gate.call(
                "workspaceFiles/readBytes",
                buildJsonObject { put("args", buildJsonObject { put("workspaceFileScopeId", sessionId); put("path", path) }) },
            ) as? JsonObject
            val raw = result?.str("base64") ?: result?.str("data") ?: result?.str("bytes") ?: result?.str("content")
                ?: error("服务端没有返回图片数据")
            android.util.Base64.decode(raw.substringAfter(',', raw), android.util.Base64.DEFAULT)
        }
    }

    suspend fun listFiles(sessionId: String, path: String): Result<List<FileEntry>> {
        val gate = gateway ?: return Result.failure(IllegalStateException("尚未连接到电脑"))
        val target = path.ifBlank { "." }
        // The descriptor on some Hosts derives the scope from the session id, others expect an
        // explicit field name; try the documented shape first and then the two aliases so a
        // version skew does not make file browsing look broken.
        val shapes = listOf(
            listOf("workspaceFileScopeId" to sessionId),
            listOf("sessionId" to sessionId),
            listOf("workspaceFileScope" to sessionId),
        )
        var lastError: Throwable? = null
        var entries: List<FileEntry>? = null
        for (shape in shapes) {
            if (entries != null) break
            try {
                // `HarnessGateway.call` already wraps the value in `payload.args`; wrapping it a
                // second time produced "arg fields do not match the descriptor: missing …".
                val result = gate.call(
                    "workspaceFiles/list",
                    buildJsonObject {
                        shape.forEach { (key, value) -> put(key, value) }
                        put("path", target)
                    },
                ) as? JsonObject ?: error("电脑没有返回目录内容")
                entries = parseEntries(result, target)
            } catch (error: Throwable) {
                lastError = error
                if (error.message?.contains("arg fields do not match") != true) throw error
            }
        }
        entries?.let { return Result.success(it) }
        return Result.failure(lastError ?: IllegalStateException("工作区文件列表不可用"))
    }

    private fun parseEntries(result: JsonObject, path: String): List<FileEntry> {
        run {
            val base = result.str("path") ?: path
            return ((result["entries"] as? kotlinx.serialization.json.JsonArray).orEmpty()).mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val name = obj.str("name") ?: return@mapNotNull null
                val type = obj.str("type") ?: obj.str("kind")
                FileEntry(
                    name = name,
                    path = if (base.isBlank() || base == ".") name else "$base/$name",
                    directory = type == "directory" || obj.bool("directory") == true,
                    bytes = obj.long("bytes") ?: obj.long("size"),
                )
            }
        }
    }

    suspend fun readFile(sessionId: String, path: String, offset: Long = 1): Result<FileText> {
        val gate = gateway ?: return Result.failure(IllegalStateException("尚未连接到电脑"))
        return runCatching {
            val result = gate.call(
                "workspaceFiles/read",
                buildJsonObject {
                    put("workspaceFileScopeId", sessionId)
                    put("path", path)
                    put("range", buildJsonObject {
                        put("offset", offset)
                        put("limit", 120)
                    })
                },
            ) as? JsonObject ?: error("电脑没有返回文件内容")
            FileText(
                text = result.str("text").orEmpty(),
                offset = result.long("offset") ?: offset,
                lines = (result.long("lines") ?: 0).toInt(),
                eof = result.bool("eof") ?: true,
                path = result.str("absolutePath") ?: path,
            )
        }
    }

    data class GitFile(
        val path: String,
        val oldPath: String?,
        val status: String,
        val additions: Long?,
        val deletions: Long?,
        val binary: Boolean,
    )

    /** One changed file as reported by `workspaceFiles/changes`. */
    data class ChangeEntry(
        val path: String,
        val status: String,
        val additions: Long?,
        val deletions: Long?,
    )

    /**
     * The watched change feed for one session.
     *
     * `workspaceFiles/changes` is the only change source the alpha gateway exposes
     * (`workspace.git.status` lives on the legacy host RPC and is rejected remotely), so the review
     * page subscribes for a few seconds, folds the frames, and closes.
     */
    suspend fun changes(sessionId: String): Result<List<ChangeEntry>> = runCatching {
        val gate = gateway ?: error("尚未连接到电脑")
        val out = LinkedHashMap<String, ChangeEntry>()
        withTimeoutOrNull(4_000) {
            gate.open(
                "workspaceFiles/changes",
                buildJsonObject { put("workspaceFileScopeId", sessionId) },
            ).collect { frame -> collectChanges(frame, out) }
        }
        if (out.isEmpty()) error("电脑没有返回改动：这台电脑可能不支持审阅接口。")
        out.values.toList()
    }

    private fun collectChanges(frame: JsonElement, out: MutableMap<String, ChangeEntry>) {
        val obj = frame as? JsonObject ?: return
        val arrays = listOf("files", "changes", "entries", "items", "paths").mapNotNull { key ->
            obj[key] as? kotlinx.serialization.json.JsonArray
        }
        val list = arrays.firstOrNull()
            ?: (frame.takeIf { it is kotlinx.serialization.json.JsonArray } as? kotlinx.serialization.json.JsonArray)
            ?: return
        list.forEach { element ->
            val entry = element as? JsonObject ?: return@forEach
            val path = entry.str("path") ?: entry.str("relativePath") ?: entry.str("file") ?: return@forEach
            val rawStatus = entry.str("status") ?: entry.str("change") ?: entry.str("kind") ?: entry.str("type")
            out[path] = ChangeEntry(
                path = path,
                status = normalizeChangeStatus(rawStatus),
                additions = entry.long("additions") ?: entry.long("insertions") ?: entry.long("added"),
                deletions = entry.long("deletions") ?: entry.long("removed") ?: entry.long("deleted"),
            )
        }
    }

    private fun normalizeChangeStatus(raw: String?): String = when (raw?.lowercase()?.take(1)) {
        "a" -> "added"
        "d" -> "deleted"
        "r" -> "renamed"
        "c" -> "copied"
        "u" -> "untracked"
        "m" -> "modified"
        else -> "modified"
    }

    /**
     * Reads `projections.values.modelSelection` / `permissions` for every listed session.
     *
     * The Host projects what each session currently runs with; the watch uses it to label the model
     * and permission rows truthfully instead of echoing its own last request.
     */
    private fun seedSessionSelections(raw: Map<String, JsonObject>) {
        val models = LinkedHashMap(_sessionModel.value)
        val permissions = LinkedHashMap(_sessionPermission.value)
        raw.forEach { (sessionId, obj) ->
            val values = obj.obj("projections")?.obj("values")
            val selection = values?.obj("modelSelection")
            val candidate = selection?.obj("next") ?: selection?.obj("lastUsed") ?: selection
            val provider = candidate?.str("provider")
            val model = candidate?.str("model")
            if (provider != null && model != null) {
                models[sessionId] = ModelOption(provider, model, candidate.str("reasoningEffort"))
            }
            // Host projection shape: {options: [{value, name, description}], currentValue}.
            // Reading it as a string always failed, so the bar fell back to the first
            // catalogue entry ("read-only") for every session.
            val permission = values?.obj("permissions")
            permission?.str("currentValue")?.let { permissions[sessionId] = it }
            val sessionOptions = ((permission?.get("options") as? kotlinx.serialization.json.JsonArray).orEmpty())
                .mapNotNull { element ->
                    val obj = element as? JsonObject ?: return@mapNotNull null
                    val value = obj.str("value") ?: return@mapNotNull null
                    value to (obj.str("name") ?: value)
                }
            if (sessionOptions.isNotEmpty() && _permissionOptions.value.isEmpty()) {
                _permissionOptions.value = sessionOptions
            }
        }
        _sessionModel.value = models
        _sessionPermission.value = permissions
    }

    /** Host catalogue of permission presets; empty when this Host cannot switch them remotely. */
    suspend fun loadPermissionOptions() {
        val gate = gateway ?: return
        runCatching {
            val result = gate.call("permissionPresets/catalog", buildJsonObject { }) as? JsonObject ?: return@runCatching
            val options = ((result["options"] as? kotlinx.serialization.json.JsonArray).orEmpty())
                .mapNotNull { element ->
                    val obj = element as? JsonObject ?: return@mapNotNull null
                    val value = obj.str("value") ?: return@mapNotNull null
                    value to (obj.str("name") ?: value)
                }
            _permissionOptions.value = options
        }
    }

    data class GitStatus(
        val isRepo: Boolean,
        val branch: String?,
        val files: List<GitFile>,
        val totalFiles: Int,
        val truncated: Boolean,
    )

    /**
     * Read-only git view of the workspace behind a session: the review page shows file names and
     * `+n / -n` counts, never the diff body (`workspace.git.read.v1`).
     */
    suspend fun gitStatus(sessionId: String): Result<GitStatus> = runCatching {
        val gate = gateway ?: error("尚未连接到电脑")
        val result = gate.call(
            "workspace.git.status",
            buildJsonObject {
                put("sessionId", sessionId)
                put("scope", "all")
            },
        ) as? JsonObject ?: error("电脑没有返回变更")
        val files = ((result["files"] as? kotlinx.serialization.json.JsonArray).orEmpty()).mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val path = obj.str("path") ?: return@mapNotNull null
            GitFile(
                path = path,
                oldPath = obj.str("oldPath"),
                status = obj.str("status") ?: "modified",
                additions = obj.long("additions"),
                deletions = obj.long("deletions"),
                binary = obj.bool("isBinary") == true,
            )
        }
        GitStatus(
            isRepo = result.bool("isGitRepo") == true,
            branch = result.str("branch"),
            files = files,
            totalFiles = (result.long("totalFiles") ?: files.size.toLong()).toInt(),
            truncated = result.bool("truncated") == true,
        )
    }

    suspend fun createSession(cwd: String?): String? {
        val gate = gateway ?: return null
        return runCatching {
            val args = buildJsonObject {
                put(
                    "request",
                    if (cwd.isNullOrBlank()) buildJsonObject { } else buildJsonObject { put("cwd", cwd) },
                )
            }
            (gate.call("session/create", args) as? JsonObject)?.str("sessionId")
        }.getOrNull()
    }

    /** Create a session inside an existing workspace (the desktop "＋" next to a project). */
    suspend fun createSessionIn(workspaceId: String, cwd: String?): String? {
        val gate = gateway ?: return null
        return runCatching {
            val args = buildJsonObject {
                put("request", buildJsonObject {
                    put("workspaceId", workspaceId)
                    if (!cwd.isNullOrBlank()) put("cwd", cwd)
                })
            }
            (gate.call("session/create", args) as? JsonObject)?.str("sessionId")
        }.getOrNull() ?: createSession(cwd)
    }

    private val _workspaces = MutableStateFlow<List<Workspace>>(emptyList())
    val workspaces: StateFlow<List<Workspace>> = _workspaces.asStateFlow()

    /** Read the Host's workspace list (baseline frame of `workspace/follow`). */
    suspend fun refreshWorkspaces(): Result<List<Workspace>> {
        val gate = gateway ?: return Result.failure(IllegalStateException("尚未连接到电脑"))
        return runCatching {
            val baseline = withTimeoutOrNull(8_000) {
                gate.open("workspace/follow", JsonObject(emptyMap()))
                    .mapNotNull { it as? JsonObject }
                    .firstOrNull { it.str("type") == "baseline" }
            } ?: error("电脑没有返回工作区列表")
            val value = baseline.obj("value") ?: baseline
            val array = (value["workspaces"] as? kotlinx.serialization.json.JsonArray)
                ?: (value["items"] as? kotlinx.serialization.json.JsonArray)
                ?: kotlinx.serialization.json.JsonArray(emptyList())
            val list = array.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val id = obj.str("workspaceId") ?: obj.str("id") ?: return@mapNotNull null
                val path = obj.str("path") ?: obj.str("root") ?: obj.str("cwd") ?: ""
                val sessions = (obj["sessionIds"] as? kotlinx.serialization.json.JsonArray)
                    ?: (obj["sessions"] as? kotlinx.serialization.json.JsonArray)
                    ?: kotlinx.serialization.json.JsonArray(emptyList())
                Workspace(
                    id = id,
                    title = obj.str("title") ?: obj.str("name") ?: "",
                    path = path,
                    sessionIds = sessions.mapNotNull {
                        (it as? JsonPrimitive)?.content
                            ?: (it as? JsonObject)?.str("sessionId")
                    },
                )
            }
            _workspaces.value = list
            list
        }
    }

    suspend fun renameWorkspace(workspaceId: String, title: String): Result<Unit> {
        val gate = gateway ?: return Result.failure(IllegalStateException("尚未连接到电脑"))
        return runCatching {
            gate.call(
                "workspace/rename",
                buildJsonObject { put("request", buildJsonObject {
                    put("workspaceId", workspaceId)
                    put("title", title)
                }) },
            )
            refreshWorkspaces()
        }
    }

    /** Delete a workspace on the Host. Sessions inside it are removed with it — confirm first. */
    suspend fun deleteWorkspace(workspaceId: String): Result<Unit> {
        val gate = gateway ?: return Result.failure(IllegalStateException("尚未连接到电脑"))
        return runCatching {
            gate.call(
                "workspace/delete",
                buildJsonObject { put("request", buildJsonObject { put("workspaceId", workspaceId) }) },
            )
            refreshWorkspaces()
            refreshSessions()
        }
    }

    suspend fun renameSession(sessionId: String, title: String) {
        val gate = gateway ?: return
        runCatching {
            gate.call(
                "session/rename",
                buildJsonObject {
                    put("request", buildJsonObject { put("sessionId", sessionId); put("title", title) })
                },
            )
            refreshSessions()
        }
    }

    suspend fun forkSession(sessionId: String): String? {
        val gate = gateway ?: return null
        return runCatching {
            val args = buildJsonObject { put("request", buildJsonObject { put("sessionId", sessionId) }) }
            (gate.call("session/fork", args) as? JsonObject)?.str("sessionId")
        }.getOrNull()
    }

    sealed interface CommandResult {
        data class Success(val text: String) : CommandResult
        data class Failure(val message: String) : CommandResult
    }

    suspend fun compactSession(sessionId: String): String? {
        val gate = gateway ?: return null
        return runCatching {
            val args = buildJsonObject {
                put("agentId", sessionId)
                put("line", "/compact")
                put("submittedAttachments", buildJsonArray { })
            }
            val result = gate.call("commands/execute", args)
            (result as? JsonObject)?.obj("result")?.str("text")
        }.getOrNull()
    }

    /** One slash command as the Host describes it, so the watch never invents command names. */
    data class HostCommand(val name: String, val description: String?, val hint: String?)

    /** Lists the commands this session actually accepts (`commands/list`). */
    suspend fun listCommands(sessionId: String): Result<List<HostCommand>> {
        val gate = gateway ?: return Result.failure(IllegalStateException("尚未连接到电脑"))
        return runCatching {
            val raw = gate.call("commands/list", buildJsonObject { put("agentId", sessionId) })
            val array = when (raw) {
                is kotlinx.serialization.json.JsonArray -> raw
                is JsonObject -> (raw["commands"] as? kotlinx.serialization.json.JsonArray)
                    ?: kotlinx.serialization.json.JsonArray(emptyList())
                else -> kotlinx.serialization.json.JsonArray(emptyList())
            }
            array.mapNotNull { entry ->
                val obj = entry as? JsonObject ?: return@mapNotNull null
                val name = obj.str("name") ?: return@mapNotNull null
                HostCommand(name, obj.str("description"), obj.obj("input")?.str("hint"))
            }
        }
    }

    /** Runs one slash command (`/compact`, `/model`, …) inside [sessionId]. */
    suspend fun runCommand(sessionId: String, line: String): CommandResult {
        val gate = gateway ?: return CommandResult.Failure("尚未连接到电脑")
        return runCatching {
            // The descriptor calls image/file inputs `submittedAttachments`; sending `images`
            // instead makes the Host answer with a null value and no error, which looked exactly
            // like "the command did nothing".
            val args = buildJsonObject {
                put("agentId", sessionId)
                put("line", line)
                put("submittedAttachments", buildJsonArray { })
            }
            val raw = gate.call("commands/execute", args)
            android.util.Log.i("DshWear", "exec raw=" + raw?.toString()?.take(400))
            if (raw == null) return CommandResult.Failure("电脑没有接受这条命令，命令要以 / 开头")
            val result = (raw as? JsonObject)?.obj("result")
            val kind = result?.str("kind")
            val text = result?.str("text").orEmpty()
            if (kind == "error") CommandResult.Failure(text.ifBlank { "命令执行失败" })
            else CommandResult.Success(text)
        }.getOrElse { CommandResult.Failure(it.message ?: "命令执行失败") }
    }

    suspend fun loadCatalog() {
        val gate = gateway ?: return
        runCatching {
            val result = gate.call("session/modelCatalog", JsonObject(emptyMap())) as? JsonObject
                ?: return@runCatching
            val options = ArrayList<ModelOption>()
            ((result["groups"] as? kotlinx.serialization.json.JsonArray).orEmpty()).forEach { group ->
                val obj = group as? JsonObject ?: return@forEach
                // The Host names provider groups `{id, name, models}`; older builds used `provider`.
                val provider = obj.str("id") ?: obj.str("provider") ?: return@forEach
                val providerLabel = obj.str("name") ?: provider
                ((obj["models"] as? kotlinx.serialization.json.JsonArray).orEmpty()).forEach { item ->
                    when (item) {
                        is JsonPrimitive -> options += ModelOption(provider, item.content, null)
                        is JsonObject -> {
                            val model = item.str("id") ?: item.str("model") ?: return@forEach
                            val modelLabel = item.str("name")
                            val effortRows = ArrayList<Pair<String, String?>>()
                            (item["reasoningEfforts"] as? kotlinx.serialization.json.JsonArray)?.forEach {
                                val id = (it as? JsonPrimitive)?.content
                                if (id != null) effortRows += id to id
                            }
                            (item.obj("reasoning")?.get("efforts") as? kotlinx.serialization.json.JsonArray)?.forEach {
                                val obj = it as? JsonObject ?: return@forEach
                                val id = obj.str("id") ?: return@forEach
                                effortRows += id to (obj.str("name") ?: id)
                            }
                            if (effortRows.isEmpty()) {
                                options += ModelOption(provider, model, null, modelLabel, providerLabel)
                            } else {
                                effortRows.forEach { (id, label) ->
                                    options += ModelOption(provider, model, id, modelLabel, providerLabel, label)
                                }
                            }
                        }
                        else -> Unit
                    }
                }
            }
            _catalog.value = options
            val default = result.obj("default")
            if (default != null) {
                _selectedModel.value = ModelOption(
                    provider = default.str("provider").orEmpty(),
                    model = default.str("model").orEmpty(),
                    reasoningEffort = default.str("reasoningEffort"),
                )
            }
        }
    }

    suspend fun selectModel(option: ModelOption, sessionId: String) {
        val gate = gateway ?: return
        runCatching {
            gate.call(
                "session/selectModel",
                buildJsonObject {
                    put(
                        "request",
                        buildJsonObject {
                            put("sessionId", sessionId)
                            put("provider", option.provider)
                            put("model", option.model)
                            option.reasoningEffort?.let { put("reasoningEffort", it) }
                        },
                    )
                },
            )
            _selectedModel.value = option
            _sessionModel.update { it + (sessionId to option) }
        }
    }

    /**
     * Applies one permission preset from the Host catalogue and records the preset it confirms.
     *
     * Returns the effective preset, or null when the Host did not answer / rejected the change — the
     * UI then keeps showing the projected value instead of pretending the switch worked.
     */
    suspend fun selectPermissionPreset(sessionId: String, preset: String): String? {
        val gate = gateway ?: return null
        val confirmed = runCatching {
            gate.call(
                "session/selectPermission",
                buildJsonObject {
                    put("request", buildJsonObject { put("sessionId", sessionId); put("preset", preset) })
                },
            ) as? JsonObject
        }.getOrNull()
        val effective = confirmed?.str("preset") ?: confirmed?.str("permissions") ?: preset
        _sessionPermission.update { it + (sessionId to effective) }
        return effective
    }

    suspend fun loadDevices(): List<RemoteDevice> {
        val creds = identity.current().credentials ?: return emptyList()
        val all = ArrayList<RemoteDevice>()
        var cursor: String? = null
        repeat(4) {
            val (page, next) = api.devices(baseUrl(), creds.accessToken, cursor)
            all += page
            cursor = next
            if (cursor.isNullOrBlank()) return@repeat
        }
        // The device list carries no liveness flag; without it a user picks a sleeping computer and
        // only learns about it through a failed connect.
        val enriched = coroutineScope {
            all.map { device ->
                async {
                    api.presence(baseUrl(), creds.accessToken, device.deviceId)
                        ?.let { device.copy(online = it) }
                        ?: device
                }
            }.awaitAll()
        }
        _devices.value = enriched
        return enriched
    }

    suspend fun pinHost(device: RemoteDevice) {
        val creds = identity.current().credentials ?: return
        val full = runCatching { api.device(baseUrl(), creds.accessToken, device.deviceId) }.getOrNull()
        val identityKey = full?.identityKey ?: device.identityKey ?: return
        val fingerprint = runCatching { api.fingerprint(identityKey) }.getOrNull()
        identity.setHost(
            PairedHost(
                serverUrl = baseUrl(),
                hostDeviceId = device.deviceId,
                hostName = device.name,
                hostPublicKey = identityKey,
                platform = device.platform,
                fingerprint = fingerprint,
                pairedAt = System.currentTimeMillis(),
            ),
        )
        _status.value = _status.value.copy(hostName = device.name)
    }

    // ------------------------------------------------------------------ chat

    fun chat(
        sessionId: String,
        creationWorkspaceId: String? = null,
        creationCwd: String? = null,
    ): ChatSession = chats.getOrPut(sessionId) {
        ChatSession(sessionId, creationWorkspaceId, creationCwd)
    }

    fun releaseChat(sessionId: String) {
        chats.remove(sessionId)?.close()
    }

    inner class ChatSession(
        val sessionId: String,
        private val creationWorkspaceId: String? = null,
        private val creationCwd: String? = null,
    ) {

        /**
         * The Host session this view is bound to.
         *
         * A draft started from a workspace uses [PENDING_ID] and only becomes a real Host session
         * when the first message is sent — otherwise tapping "＋" and backing out would leave an
         * empty session on the computer.
         */
        @Volatile
        var liveId: String = sessionId
            private set

        val isPending: Boolean get() = liveId == PENDING_ID

        private val reducer = ChatReducer()
        private val _state = MutableStateFlow(ChatState())
        val state: StateFlow<ChatState> = _state.asStateFlow()

        private var job: Job? = null
        private val outgoing = Channel<Unit>(capacity = 1)

        fun open() {
            if (job != null) return
            if (isPending) {
                _state.value = _state.value.copy(loading = false)
                return
            }
            job = scope.launch { follow() }
        }

        fun close() {
            job?.cancel()
            job = null
        }

        private suspend fun follow() {
            val gate = gateway
            if (gate == null) {
                _state.value = _state.value.copy(loading = false, error = "未连接电脑")
                return
            }
            _state.value = _state.value.copy(loading = true, error = null)
            val args = buildJsonObject {
                put(
                    "request",
                    buildJsonObject {
                        put(
                            "address",
                            buildJsonObject {
                                put("kind", "session")
                                put("sessionId", liveId)
                            },
                        )
                        put("maxMessages", settings.settings.value.historyPageSize)
                        put("assistantStream", true)
                    },
                )
            }
            runCatching {
                gate.open("session/follow", args).collect { frame ->
                    val obj = frame as? JsonObject ?: return@collect
                    reducer.applyFrame(obj)
                    publish()
                }
            }.onFailure { error ->
                _state.value = _state.value.copy(loading = false, error = error.message ?: "无法打开会话")
            }
            _state.value = _state.value.copy(loading = false)
        }

        private fun publish() {
            _state.value = _state.value.copy(
                rows = reducer.rows,
                running = reducer.running,
                title = reducer.title ?: _state.value.title,
                hasMore = reducer.hasMore,
                usage = reducer.usage,
                contextTokens = reducer.contextTokens,
                usageCeiling = reducer.usageCeiling,
                turns = reducer.turns,
                loading = false,
            )
        }

        fun onRunningChanged(running: Boolean) {
            reducer.setRunning(running)
            publish()
        }

        fun onApproval(approval: ChatReducer.Approval) {
            reducer.setApproval(approval)
            publish()
        }

        fun onAsked(asked: ChatReducer.Asked) {
            reducer.setAsked(asked)
            publish()
        }

        fun clearPending(eventId: String) {
            if (reducer.approval?.eventId == eventId) reducer.setApproval(null)
            if (reducer.asked?.eventId == eventId) reducer.setAsked(null)
            publish()
        }

        suspend fun send(text: String, steer: Boolean): String? {
            val gate = gateway ?: return "未连接电脑"
            if (text.isBlank()) return null
            _state.value = _state.value.copy(sending = true)
            if (isPending) {
                val created = createPendingSession()
                if (created == null) {
                    _state.value = _state.value.copy(sending = false)
                    return "无法在电脑上创建会话"
                }
                liveId = created
                refreshSessions()
                job?.cancel()
                job = scope.launch { follow() }
            }
            val result = runCatching {
                val args = buildJsonObject {
                    put(
                        "request",
                        buildJsonObject {
                            put("requestId", com.kuinone.dsh.protocol.WireJson.newMessageId())
                            put("sessionId", liveId)
                            put("mode", if (steer) "steer" else "queue")
                            put(
                                "content",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("type", "text")
                                            put("text", text)
                                        },
                                    )
                                },
                            )
                            put("clientTimeZone", TimeZone.getDefault().id)
                        },
                    )
                }
                gate.call("session/prompt", args)
                null
            }.getOrElse { error -> error.message ?: "发送失败" }
            _state.value = _state.value.copy(sending = false)
            return result
        }

        suspend fun stop() {
            val gate = gateway ?: return
            runCatching {
                gate.call(
                    "session/cancel",
                    buildJsonObject { put("request", buildJsonObject { put("sessionId", liveId) }) },
                )
            }
        }

        private suspend fun createPendingSession(): String? =
            if (!creationWorkspaceId.isNullOrBlank()) {
                createSessionIn(creationWorkspaceId, creationCwd)
            } else {
                createSession(creationCwd)
            }

        suspend fun answerApproval(allowed: Boolean): String? {
            val approval = reducer.approval ?: return null
            val gate = gateway ?: return "未连接电脑"
            val clientId = eventsClientId ?: return "事件通道未就绪"
            return runCatching {
                gate.call(
                    "${EVENTS_ENDPOINT}/result",
                    buildJsonObject {
                        put("clientId", clientId)
                        put("eventId", approval.eventId)
                        put(
                            "outcome",
                            buildJsonObject {
                                put("kind", "result")
                                put("value", if (allowed) "allowed-once" else "rejected")
                            },
                        )
                    },
                )
                reducer.setApproval(null)
                publish()
                null
            }.getOrElse { it.message ?: "提交失败" }
        }

        suspend fun answerQuestion(selected: Map<String, List<String>>, custom: String?): String? {
            val asked = reducer.asked ?: return null
            val gate = gateway ?: return "未连接电脑"
            val clientId = eventsClientId ?: return "事件通道未就绪"
            return runCatching {
                val answers = buildJsonArray {
                    asked.questions.forEach { question ->
                        add(
                            buildJsonObject {
                                put("id", question.id)
                                put(
                                    "selected",
                                    buildJsonArray {
                                        selected[question.id].orEmpty().forEach { add(JsonPrimitive(it)) }
                                    },
                                )
                                if (!custom.isNullOrBlank() && question.id == asked.questions.first().id) {
                                    put("custom", custom)
                                }
                            },
                        )
                    }
                }
                gate.call(
                    "${EVENTS_ENDPOINT}/result",
                    buildJsonObject {
                        put("clientId", clientId)
                        put("eventId", asked.eventId)
                        put(
                            "outcome",
                            buildJsonObject {
                                put("kind", "result")
                                put("value", buildJsonObject { put("answers", answers) })
                            },
                        )
                    },
                )
                reducer.setAsked(null)
                publish()
                null
            }.getOrElse { it.message ?: "提交失败" }
        }

        @Volatile private var paging = false

        suspend fun loadOlder(): Boolean {
            // Scrolling fires this on every settled frame; overlapping pages used to
            // interleave the same records into the list, which crashed the lazy list.
            if (paging) return false
            paging = true
            try {
                return loadOlderPage()
            } finally {
                paging = false
            }
        }

        private suspend fun loadOlderPage(): Boolean {
            val gate = gateway ?: return false
            val oldest = reducer.rows.firstOrNull()?.seq ?: return false
            return runCatching {
                val args = buildJsonObject {
                    put(
                        "request",
                        buildJsonObject {
                            put(
                                "address",
                                buildJsonObject {
                                    put("kind", "session")
                                    put("sessionId", liveId)
                                },
                            )
                            put("throughSeq", oldest)
                            put("beforeSeq", oldest - 1)
                            put("maxMessages", settings.settings.value.historyPageSize)
                        },
                    )
                }
                val page = gate.call("session/page", args) as? JsonObject
                if (page != null) {
                    reducer.applyFrame(buildJsonObject { put("type", "page"); put("records", page["records"] ?: buildJsonArray { }); put("hasMore", page["hasMore"] ?: JsonPrimitive(false)) })
                    publish()
                }
                true
            }.getOrDefault(false)
        }
    }

    /** Human-readable transport snapshot for the About screen. */
    fun diagnostics(): String = buildString {
        val s = status.value
        appendLine("phase=${s.phase}")
        appendLine("server=${baseUrl()}")
        appendLine("socket=${controlSocketUrl()}")
        appendLine("host=${identity.current().host?.hostName ?: "-"}")
        appendLine("sessions=${sessions.value.size}")
        appendLine("catalog=${catalog.value.size}")
        appendLine("eventClient=${if (eventsClientId != null) "ready" else "none"}")
        appendLine("chats=${chats.size}")
        if (s.message != null) appendLine("message=${s.message}")
        transport?.let { appendLine("relay=${it.phase.value}") ; it.failure.value?.let { f -> appendLine("relayFailure=$f") } }
    }

    companion object {
        const val EVENTS_ENDPOINT = "\$events"

        /** Placeholder id for a draft session that has not been created on the Host yet. */
        const val PENDING_ID = "pending"
    }
}

internal fun JsonElement.jsonString(): String? = (this as? JsonPrimitive)?.content

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.content
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.content?.toLongOrNull()
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
