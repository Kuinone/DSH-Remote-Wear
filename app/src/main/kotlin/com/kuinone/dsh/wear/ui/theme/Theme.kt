package com.kuinone.dsh.wear.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.MotionScheme
import androidx.wear.compose.material3.Typography
import com.kuinone.dsh.wear.data.Accent
import com.kuinone.dsh.wear.data.ThemeMode
import com.kuinone.dsh.wear.data.WearSettings

private class Ramp(
    val primary: Color,
    val primaryDim: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
)

private fun rampFor(accent: Accent): Ramp = when (accent) {
    Accent.AZURE -> Ramp(Color(0xFF6AA6FF), Color(0xFF3D74D9), Color(0xFF12305C), Color(0xFFD8E6FF))
    Accent.DEEPSEEK -> Ramp(Color(0xFF7B93FF), Color(0xFF4459D8), Color(0xFF1B2555), Color(0xFFDDE3FF))
    Accent.EMERALD -> Ramp(Color(0xFF48D3A0), Color(0xFF1F9169), Color(0xFF0F3A2C), Color(0xFFCCF1E3))
    Accent.VIOLET -> Ramp(Color(0xFFBB9FFF), Color(0xFF7A5BD0), Color(0xFF2A2148), Color(0xFFE9E0FF))
    Accent.AMBER -> Ramp(Color(0xFFFFC463), Color(0xFFC08A1F), Color(0xFF3B2B0F), Color(0xFFFFEBC5))
    Accent.GRAPHITE -> Ramp(Color(0xFFBCC8D4), Color(0xFF75828F), Color(0xFF232B33), Color(0xFFE2E8EF))
}

private fun darkScheme(accent: Accent): ColorScheme {
    val r = rampFor(accent)
    return ColorScheme(
        primary = r.primary,
        primaryDim = r.primaryDim,
        primaryContainer = r.primaryContainer,
        onPrimary = Color(0xFF06111F),
        onPrimaryContainer = r.onPrimaryContainer,
        secondary = Color(0xFF9AA9BC),
        secondaryDim = Color(0xFF6C7B8D),
        secondaryContainer = Color(0xFF1A232E),
        onSecondary = Color(0xFF08111A),
        onSecondaryContainer = Color(0xFFDCE5F0),
        tertiary = Color(0xFF65D8C6),
        tertiaryDim = Color(0xFF2F9E8F),
        tertiaryContainer = Color(0xFF10332D),
        onTertiary = Color(0xFF03201B),
        onTertiaryContainer = Color(0xFFC9F6EC),
        background = Color(0xFF0B0F14),
        onBackground = Color(0xFFE7EDF5),
        surfaceContainerLow = Color(0xFF101720),
        surfaceContainer = Color(0xFF141C26),
        surfaceContainerHigh = Color(0xFF1B242F),
        onSurface = Color(0xFFE7EDF5),
        onSurfaceVariant = Color(0xFFA6B3C3),
        outline = Color(0xFF34404E),
        outlineVariant = Color(0xFF212A35),
        error = Color(0xFFFF8A80),
        errorDim = Color(0xFFD1615A),
        errorContainer = Color(0xFF3B1512),
        onError = Color(0xFF2B0705),
        onErrorContainer = Color(0xFFFFDAD6),
    )
}

private fun lightScheme(accent: Accent): ColorScheme {
    val r = rampFor(accent)
    return ColorScheme(
        primary = Color(0xFF1D4FD0),
        primaryDim = Color(0xFF12307F),
        primaryContainer = r.onPrimaryContainer,
        onPrimary = Color(0xFFFFFFFF),
        onPrimaryContainer = Color(0xFF0A1730),
        secondary = Color(0xFF4C5967),
        secondaryDim = Color(0xFF2F3944),
        secondaryContainer = Color(0xFFE3EAF3),
        onSecondary = Color(0xFFFFFFFF),
        onSecondaryContainer = Color(0xFF111720),
        tertiary = Color(0xFF0E7A69),
        tertiaryDim = Color(0xFF095448),
        tertiaryContainer = Color(0xFFD2F0EA),
        onTertiary = Color(0xFF04231E),
        onTertiaryContainer = Color(0xFF04231E),
        background = Color(0xFFF6F8FB),
        onBackground = Color(0xFF111720),
        surfaceContainerLow = Color(0xFFFBFCFE),
        surfaceContainer = Color(0xFFF1F4F9),
        surfaceContainerHigh = Color(0xFFE9EEF5),
        onSurface = Color(0xFF111720),
        onSurfaceVariant = Color(0xFF4C5967),
        outline = Color(0xFFC7D1DD),
        outlineVariant = Color(0xFFE0E7EF),
        error = Color(0xFFB3261E),
        errorDim = Color(0xFF8C1D18),
        errorContainer = Color(0xFFFFDAD6),
        onError = Color(0xFFFFFFFF),
        onErrorContainer = Color(0xFF410E0B),
    )
}

/** Settings exposed to every composable without prop drilling. */
val LocalWearSettings = compositionLocalOf { WearSettings() }

/** True while the system asks for ambient (low-power, low-bit) rendering. */
val LocalAmbient = compositionLocalOf { false }

private fun com.kuinone.dsh.wear.data.TextSize.scale(): Float = when (this) {
    com.kuinone.dsh.wear.data.TextSize.SMALL -> 0.88f
    com.kuinone.dsh.wear.data.TextSize.MEDIUM -> 1f
    com.kuinone.dsh.wear.data.TextSize.LARGE -> 1.12f
    com.kuinone.dsh.wear.data.TextSize.XLARGE -> 1.26f
}

private fun com.kuinone.dsh.wear.data.Density.scale(): Float = when (this) {
    com.kuinone.dsh.wear.data.Density.COMPACT -> 0.94f
    com.kuinone.dsh.wear.data.Density.BALANCED -> 1f
    com.kuinone.dsh.wear.data.Density.ROOMY -> 1.08f
}

/** Grey-on-black palette used while the watch is in always-on (ambient) mode. */
private fun ambientScheme(base: ColorScheme): ColorScheme = ColorScheme(
    primary = Color(0xFFB8C4D9),
    primaryDim = Color(0xFF7E8899),
    primaryContainer = Color(0xFF000000),
    onPrimary = Color(0xFF0A0A0A),
    onPrimaryContainer = Color(0xFFB8C4D9),
    secondary = Color(0xFFA8B0BD),
    secondaryDim = Color(0xFF767D88),
    secondaryContainer = Color(0xFF000000),
    onSecondary = Color(0xFF0A0A0A),
    onSecondaryContainer = Color(0xFFA8B0BD),
    tertiary = Color(0xFFA8B0BD),
    tertiaryDim = Color(0xFF767D88),
    tertiaryContainer = Color(0xFF000000),
    onTertiary = Color(0xFF0A0A0A),
    onTertiaryContainer = Color(0xFFA8B0BD),
    surfaceContainerLow = Color(0xFF000000),
    surfaceContainer = Color(0xFF000000),
    surfaceContainerHigh = Color(0xFF000000),
    onSurface = Color(0xFF9AA0A6),
    onSurfaceVariant = Color(0xFF6B7075),
    outline = Color(0xFF3A3F44),
    outlineVariant = Color(0xFF24282B),
    background = Color(0xFF000000),
    onBackground = Color(0xFF9AA0A6),
    error = Color(0xFFC07A78),
    errorDim = Color(0xFF8A5654),
    errorContainer = Color(0xFF000000),
    onError = Color(0xFF0A0A0A),
    onErrorContainer = Color(0xFFC07A78),
)

/**
 * Wear M3 ships generous line heights, which makes button and chip labels sit visually high and
 * inflate every card. Trimming the leading and centring the remaining line box fixes both: text is
 * optically centred in its container and single-line rows keep their intended height.
 */
private fun TextStyle.tight(): TextStyle = copy(
    lineHeight = fontSize,
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None,
    ),
    // Android still reserves the font's ascent/descent padding unless this is off; with it on,
    // a CJK glyph sits a few pixels high inside every row even though the line box is centred.
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

private fun tightTypography(): Typography {
    val base = Typography()
    return Typography(
        displayLarge = base.displayLarge.tight(),
        displayMedium = base.displayMedium.tight(),
        displaySmall = base.displaySmall.tight(),
        titleLarge = base.titleLarge.tight().copy(fontWeight = FontWeight.Medium),
        titleMedium = base.titleMedium.tight().copy(fontWeight = FontWeight.Medium),
        bodyLarge = base.bodyLarge.tight(),
        bodyMedium = base.bodyMedium.tight(),
        bodySmall = base.bodySmall.tight(),
        labelLarge = base.labelLarge.tight().copy(fontWeight = FontWeight.Medium),
        labelMedium = base.labelMedium.tight().copy(fontWeight = FontWeight.Medium),
        labelSmall = base.labelSmall.tight(),
    )
}

/** Raises foreground/outline contrast without changing the accent hue. */
private fun ColorScheme.boosted(): ColorScheme = copy(
    onSurface = if (onSurface.luminance() < 0.5f) Color(0xFF0A0D11) else Color(0xFFF5F8FC),
    onSurfaceVariant = if (onSurface.luminance() < 0.5f) Color(0xFF3F4A57) else Color(0xFFC6D0DC),
    onBackground = if (onSurface.luminance() < 0.5f) Color(0xFF0A0D11) else Color(0xFFF5F8FC),
    outline = if (onSurface.luminance() < 0.5f) Color(0xFF6C7A8A) else Color(0xFF5A6674),
    outlineVariant = if (onSurface.luminance() < 0.5f) Color(0xFF3C4652) else Color(0xFF8C97A4),
)

private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

val LocalHighContrast = staticCompositionLocalOf { false }

@Composable
fun DshTheme(settings: WearSettings, ambient: Boolean = false, content: @Composable () -> Unit) {
    val dark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val scheme = remember(settings.accent, dark, ambient, settings.highContrast) {
        val base = if (dark) darkScheme(settings.accent) else lightScheme(settings.accent)
        // Ambient keeps the pixel count low: black surfaces, dim foreground, no containers.
        when {
            ambient -> ambientScheme(base)
            settings.highContrast -> base.boosted()
            else -> base
        }
    }
    val motion = remember(settings.expressiveMotion) {
        // M3 Expressive motion: springy, spatial-by-default transitions.
        if (settings.expressiveMotion) MotionScheme.expressive() else MotionScheme.standard()
    }
    val base = LocalDensity.current
    val textScale = settings.textSize.scale() * settings.density.scale()
    val density = remember(base, textScale) { Density(base.density * textScale, base.fontScale) }
    CompositionLocalProvider(
            LocalHighContrast provides settings.highContrast,
        LocalWearSettings provides settings,
        LocalAmbient provides ambient,
        LocalDensity provides density,
    ) {
        MaterialTheme(colorScheme = scheme, typography = tightTypography(), motionScheme = motion, content = content)
    }
}
