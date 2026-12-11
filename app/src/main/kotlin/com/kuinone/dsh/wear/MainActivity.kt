package com.kuinone.dsh.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kuinone.dsh.wear.ui.AppNav
import com.kuinone.dsh.wear.ui.screens.acceptPairingRaw
import com.kuinone.dsh.wear.ui.theme.DshTheme
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text

/** Always-on screen that shows only the clock, for people who would rather not flash messages. */
@Composable
private fun AmbientClock() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = remember {
                java.time.LocalTime.now().let { String.format("%02d:%02d", it.hour, it.minute) }
            },
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

class MainActivity : ComponentActivity() {

    // Android 13+ hides every notification until the user grants this; asking on first launch is
    // the difference between "turn finished" alerts and silence.
    private val notifyPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted -> DshWearApp.notificationsAllowed = granted }

    private fun ensureNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT < 33) {
            DshWearApp.notificationsAllowed = true
            return
        }
        val ctx = this
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            ctx, android.Manifest.permission.POST_NOTIFICATIONS,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        DshWearApp.notificationsAllowed = granted
        if (!granted) runCatching { notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    }

    override fun onStart() {
        super.onStart()
        // Alerts are suppressed while the user is looking at the watch.
        DshWearApp.foreground = true
    }

    override fun onStop() {
        DshWearApp.foreground = false
        // The keep-alive service is started when the UI leaves the foreground: the main thread is
        // idle then, so the service's onCreate can call startForeground inside the 5 s budget.
        val app = application as DshWearApp
        if (app.settingsStore.current.alertsEnabled) {
            app.startAlertsWhenIdle(true)
        }
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { ensureNotificationPermission() }
        val app = application as DshWearApp
        app.previewMode = intent?.getBooleanExtra("dsh_preview", false) == true
        app.pendingCommand = intent?.getStringExtra("dsh_cmd")
        var startRoute = intent?.getStringExtra("dsh_route")
        // `am start … --es dsh_pair_url <link>` pairs without touching the screen: the same parser
        // the scanner uses, so nothing is special-cased for testing.
        intent?.getStringExtra("dsh_action")?.let { app.runDebugAction(it) }
        intent?.getStringExtra("dsh_pair_url")?.let { link ->
            val error = app.acceptPairingRaw(link)
            android.util.Log.i("DshWear", "pair_url extra: err=$error")
            if (error == null) startRoute = com.kuinone.dsh.wear.ui.Routes.PAIRING
        }
        val ambient = AmbientUi(this).also { it.start() }
        setContent {
            val settings by app.settingsStore.settings.collectAsStateWithLifecycle()
            val isAmbient by ambient.isAmbient.collectAsStateWithLifecycle()
            DshTheme(settings = settings, ambient = isAmbient) {
                if (isAmbient && settings.hideContentInAmbient) {
                    AmbientClock()
                } else {
                    AppNav(app, startRoute)
                }
            }
        }
    }

    /**
     * `am start` on an already-running activity goes through here, not onCreate. Acceptance runs
     * rely on that, because relaunching from a warm task is what a tester would do.
     */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        val app = application as DshWearApp
        intent.getStringExtra("dsh_action")?.let { app.runDebugAction(it) }
    }
}
