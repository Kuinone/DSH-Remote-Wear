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
        val app = application as DshWearApp
        app.previewMode = intent?.getBooleanExtra("dsh_preview", false) == true
        val startRoute = intent?.getStringExtra("dsh_route")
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
}
