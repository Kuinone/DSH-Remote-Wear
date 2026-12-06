package com.kuinone.dsh.wear.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * The settings-facing switchboard for the background watcher.
 *
 * Everything here is best effort: a watch that refuses to start a foreground service, or lacks the
 * battery-exemption dialog, must not take the UI down with it.
 */
object AlertControl {

    fun start(context: Context) {
        runCatching { AlertService.start(context) }
        runCatching {
            val minutes = com.kuinone.dsh.wear.data.SettingsStore(context.applicationContext)
                .settings.value.alertPollMinutes
            KeepAlive.schedule(context, minutes)
        }
    }

    fun stop(context: Context) {
        runCatching { AlertService.stop(context) }
        runCatching { KeepAlive.cancel(context) }
    }

    /** True when Android is free to freeze or kill the watcher while the screen is off. */
    fun batteryOptimized(context: Context): Boolean {
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return !power.isIgnoringBatteryOptimizations(context.packageName)
    }

    /**
     * Asks the user to exempt this app from battery optimization.
     *
     * On Wear OS 2 there is no per-app "unrestricted" toggle in Settings, so the direct request
     * dialog is the only reliable path; if the OEM removed it, fall back to the battery list.
     */
    fun requestBatteryExemption(context: Context) {
        if (!batteryOptimized(context)) return
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { context.startActivity(direct) }.isSuccess
        if (!ok) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }
}

/**
 * Restarts the watcher after a reboot or an app update.
 *
 * `setPersisted(true)` should survive a reboot on its own, but several Wear OS 2 builds drop
 * persisted jobs, so the boot broadcast re-schedules it as well.
 */
class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: android.content.Context, intent: android.content.Intent?) {
        val action = intent?.action ?: return
        if (action != android.content.Intent.ACTION_BOOT_COMPLETED &&
            action != android.content.Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val app = context.applicationContext as? com.kuinone.dsh.wear.DshWearApp ?: return
        val settings = app.settingsStore.settings.value
        AlertKeepAlive.schedule(context)
        if (settings.alertsEnabled && settings.resilientConnection) AlertService.start(context)
    }
}
