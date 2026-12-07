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

    /** Forced by a debug intent extra; lets screenshots exercise the UI without a paired host. */
    var previewMode: Boolean = false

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
