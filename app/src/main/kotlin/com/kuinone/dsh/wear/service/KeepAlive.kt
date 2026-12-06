package com.kuinone.dsh.wear.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.util.Log

/**
 * Keeps the alert service alive across Doze and OEM task killers.
 *
 * Wear OS 2 has no Shizuku (it cannot even be installed there) and no reliable battery-optimisation
 * exemption UI, so the strongest mechanism available to an ordinary app is an exact alarm: alarms set
 * with [AlarmManager.setExactAndAllowWhileIdle] fire even in Doze, which restarts the foreground
 * service if the system killed the process. The cost is one wake-up per [period minutes], which is
 * the lowest cadence that still honours the "task finished" notification promise.
 */
object KeepAlive {

    const val ACTION_WAKE = "com.kuinone.dsh.wear.action.WAKE"
    private const val REQUEST_CODE = 2401
    private const val TAG = "DshKeepAlive"

    fun schedule(context: Context, minutes: Int) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val interval = minutes.coerceIn(1, 30) * 60_000L
        val at = System.currentTimeMillis() + interval
        val pending = pendingIntent(context, PendingIntent.FLAG_UPDATE_CURRENT)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            } else {
                manager.setExact(AlarmManager.RTC_WAKEUP, at, pending)
            }
        } catch (error: SecurityException) {
            // Doze-exempt exact alarms can be denied on some ROMs; the inexact variant still runs.
            Log.w(TAG, "exact alarm refused, falling back", error)
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    fun cancel(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        manager.cancel(pendingIntent(context, PendingIntent.FLAG_UPDATE_CURRENT))
    }

    /** Human readable state for the settings screen: are we exempt from Doze or not. */
    fun describe(context: Context?): String {
        if (context == null) return "未知"
        val manager = context.getSystemService(PowerManager::class.java) ?: return "未知"
        val ignoring = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            manager.isIgnoringBatteryOptimizations(context.packageName)
        } else {
            true
        }
        return if (ignoring) "已在电池白名单" else "未在白名单（靠精确闹钟保活）"
    }

    private fun pendingIntent(context: Context, flags: Int): PendingIntent {
        val intent = Intent(context, KeepAliveReceiver::class.java).setAction(ACTION_WAKE)
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags or PendingIntent.FLAG_IMMUTABLE)
    }
}

/** Wakes the process once per period; the service's own loop does the actual polling. */
class KeepAliveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != KeepAlive.ACTION_WAKE) return
        AlertService.start(context)
        val minutes = runCatching {
            com.kuinone.dsh.wear.data.SettingsStore(context.applicationContext)
                .settings.value.alertPollMinutes
        }.getOrDefault(3)
        KeepAlive.schedule(context, minutes)
    }
}
