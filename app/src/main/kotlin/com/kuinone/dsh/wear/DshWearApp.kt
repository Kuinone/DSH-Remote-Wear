package com.kuinone.dsh.wear

import android.app.Application
import com.kuinone.dsh.wear.data.ApiException
import com.kuinone.dsh.wear.data.DshClient
import com.kuinone.dsh.wear.data.IdentityStore
import com.kuinone.dsh.wear.data.PairingSession
import com.kuinone.dsh.wear.data.RemoteApi
import com.kuinone.dsh.wear.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import com.kuinone.dsh.wear.service.AlertControl
import com.kuinone.dsh.wear.service.AlertKeepAlive
import com.kuinone.dsh.wear.service.AlertService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** A pairing hand-off between the scanner and the pairing screen. */
sealed interface PendingPairing {
    /** `https://<server>/pair#v1.<ticket>` — must be resolved against the server first. */
    data class Ticket(val base: String, val ticket: String) : PendingPairing

    /** Legacy JSON QR — the session is already fully described. */
    data class Session(val base: String, val session: PairingSession) : PendingPairing
}

class DshWearApp : Application() {

    lateinit var settingsStore: SettingsStore
    lateinit var identityStore: IdentityStore
    lateinit var client: DshClient
    lateinit var api: RemoteApi

    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Which workspace groups are collapsed in the session list.
     *
     * Lives on the Application so the list keeps its shape when a session screen comes back; a
     * screen-local `remember` would reset on every navigation.
     */
    val workspaceCollapsed: androidx.compose.runtime.snapshots.SnapshotStateMap<String, Boolean> =
        androidx.compose.runtime.mutableStateMapOf()

    /** Set by the scanner, consumed by the pairing screen. */
    var pendingPairing: PendingPairing? = null

    /** A pairing link handed in by an `am start --es dsh_pair_url …` launch, consumed once by the UI. */
    var autoPairRaw: String? = null

    /** Forced by a debug intent extra; lets screenshots exercise the UI without a paired host. */
    var previewMode: Boolean = false

    /**
     * Test hook for on-device acceptance runs: `am start … --es dsh_action "pin:<sessionId>"`.
     * Drives the very same client calls the UI uses, so a logcat line is end-to-end evidence.
     * Verbs: `order`, `pin:<id>`, `unpin:<id>`, `cmd:<id>:<line>`.
     */
    /** `am start --es dsh_cmd "/acp"` pre-fills the command field so a tester can press 执行. */
    @Volatile
    var pendingCommand: String? = null
    fun consumePendingCommand(): String? = pendingCommand.also { pendingCommand = null }

    fun runDebugAction(spec: String) {
        appScope.launch(Dispatchers.IO) {
            val verb = spec.substringBefore(':')
            val rest = spec.removePrefix(verb).removePrefix(":")
            fun log(m: String) = android.util.Log.i("DshWearDbg", m)
            // The UI kicks the connector off on first composition; poll until the relay is up.
            var waited = 0
            while (client.sessions.value.isEmpty() && waited < 90_000) {
                kotlinx.coroutines.delay(3_000)
                waited += 3_000
                runCatching { client.refreshSessions() }
            }
            log("sessions=" + client.sessions.value.size + " after " + waited + "ms")
            runCatching {
                when (verb) {
                    "order" -> {
                        client.refreshSessions()
                        log("order=" + client.sessions.value.take(8).joinToString(" | ") {
                            "${it.title.ifBlank { "<blank>" }}${if (it.sessionId in client.pinned.value) "*" else "" }#${it.sessionId.take(8)}"
                        })
                    }
                    "pin", "unpin" -> {
                        // An all-digit argument means "the Nth row of the current list", which is
                        // what a screenshot-driven test can address without copying IDs around.
                        val target = rest.toIntOrNull()
                            ?.let { i -> client.sessions.value.getOrNull(i)?.sessionId }
                            ?: rest
                        val r = client.setPinned(target, verb == "pin")
                        log("$verb(${target.take(12)}) -> ${r.exceptionOrNull() ?: "ok"}")
                        client.refreshSessions()
                        kotlinx.coroutines.delay(400)
                        log("after: pinned=" + client.pinned.value.map { it.take(8) })
                        log("order=" + client.sessions.value.take(6).joinToString(" | ") {
                            "${it.title.ifBlank { "<blank>" }}${if (it.sessionId in client.pinned.value) "*" else "" }#${it.sessionId.take(8)}"
                        })
                    }
                    "cmd" -> {
                        val id = rest.substringBefore(':')
                        val line = rest.substringAfter(':').ifBlank { "/help" }
                        val r = client.runCommand(id, line)
                        log("cmd(${id.take(8)}, $line) -> $r")
                    }
                    "raw", "raw64" -> {
                        // `am start` mangles braces and quotes, so arguments arrive base64-encoded.
                        val cap = rest.substringBefore(':')
                        val payload = rest.substringAfter(':', "e30=")
                        val argText = if (verb == "raw64") {
                            String(android.util.Base64.decode(payload, android.util.Base64.DEFAULT), Charsets.UTF_8)
                        } else {
                            payload
                        }
                        val arg = kotlinx.serialization.json.Json.parseToJsonElement(argText)
                        val res = client.debugGateway()?.call(cap, arg)
                        log("raw $cap -> ${res?.toString()?.take(1500)}")
                    }
                    else -> log("unknown action $spec")
                }
            }.onFailure { log("$verb failed: $it") }
        }
    }

    /** True when sample data should stand in for a live connection. */
    fun demoActive(settings: com.kuinone.dsh.wear.data.WearSettings): Boolean =
        previewMode || settings.demoMode

    /**
     * Brings up the always-on notification service a few seconds after the UI stops competing for
     * the main thread.
     *
     * `startForegroundService` only gives the service five seconds to call `startForeground`; a cold
     * Compose start on Wear OS 2 blocked the main thread for ~13 s in testing and the pending start
     * turned into a RemoteServiceException that killed the app.
     */
    fun startAlertsWhenIdle(enabled: Boolean) {
        if (!enabled) return
        Thread {
            try {
                Thread.sleep(1_500)
            } catch (interrupted: InterruptedException) {
                return@Thread
            }
            runCatching { AlertControl.start(this) }
            runCatching { AlertKeepAlive.schedule(this) }
        }.apply { isDaemon = true }.start()
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        settingsStore = SettingsStore(this)
        identityStore = IdentityStore(this)
        api = RemoteApi(RemoteApi.DefaultClient)
        client = DshClient(appScope, identityStore, settingsStore, api)

        // Reconnect on cold start so the watch reflects the desktop without user action.
        val stored = identityStore.current()
        if (stored.host != null && stored.credentials != null && settingsStore.settings.value.autoReconnect) {
            appScope.launch {
                runCatching { client.connect() }
            }
        }
    }

    companion object {

        /** Set once the user grants POST_NOTIFICATIONS (API 33+); false everywhere else. */
        @Volatile
        var notificationsAllowed: Boolean = false

        /** Process-wide handle for components Android instantiates for us (services, jobs). */
        lateinit var instance: DshWearApp
            private set

        /** True while some activity is visible: background alerts are suppressed when it is set. */
        @Volatile
        var foreground: Boolean = false
    }

    fun friendlyError(error: Throwable): String = when (error) {
        is ApiException -> error.message ?: error.code
        else -> error.message ?: "未知错误"
    }
}
