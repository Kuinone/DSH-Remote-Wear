package com.kuinone.dsh.wear.ui

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.kuinone.dsh.wear.data.HapticsLevel
import com.kuinone.dsh.wear.ui.theme.LocalWearSettings

/** Things worth a buzz on a 1.4 inch screen, where there is little room for visual feedback. */
enum class Haptic {
    /** Menu / chip / toggle confirmation. */
    Tick,

    /** A prompt left the watch. */
    Send,

    /** The desktop is waiting for a decision. */
    Approval,

    /** Something went wrong. */
    Error,
}

/**
 * Plays the short buzzes Wear apps use. Strength follows the user's haptic setting, and turning the
 * setting off silences everything (including "haptic on approval").
 */
@Composable
fun rememberHaptics(): (Haptic) -> Unit {
    val context = LocalContext.current
    val level = LocalWearSettings.current.haptics
    val settings = LocalWearSettings.current
    return remember(context, level, settings.hapticOnApproval, settings.hapticOnStreamStart) {
        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        { event ->
            if (level == HapticsLevel.OFF || vibrator == null || !vibrator.hasVibrator()) {
                // nothing to do
            } else if (event == Haptic.Approval && !settings.hapticOnApproval) {
                // user asked for a quiet approval
            } else {
                val (millis, amplitude) = when (event) {
                    Haptic.Tick -> 8L to 60
                    Haptic.Send -> 14L to 110
                    Haptic.Approval -> 90L to 170
                    Haptic.Error -> 40L to 200
                }
                val scaled = when (level) {
                    HapticsLevel.OFF -> 0
                    HapticsLevel.LIGHT -> amplitude * 6 / 10
                    HapticsLevel.NORMAL -> amplitude
                    HapticsLevel.STRONG -> (amplitude * 12 / 10).coerceAtMost(255)
                }
                runCatching {
                    vibrator.vibrate(VibrationEffect.createOneShot(millis, scaled))
                }
            }
        }
    }
}
