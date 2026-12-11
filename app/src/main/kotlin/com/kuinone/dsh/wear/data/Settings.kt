package com.kuinone.dsh.wear.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class ThemeMode { @SerialName("system") SYSTEM, @SerialName("dark") DARK, @SerialName("light") LIGHT }

@Serializable
enum class Accent { @SerialName("azure") AZURE, @SerialName("deepseek") DEEPSEEK, @SerialName("emerald") EMERALD, @SerialName("violet") VIOLET, @SerialName("amber") AMBER, @SerialName("graphite") GRAPHITE }

@Serializable
enum class BubbleStyle { @SerialName("soft") SOFT, @SerialName("tinted") TINTED, @SerialName("solid") SOLID, @SerialName("minimal") MINIMAL }

@Serializable
enum class HapticsLevel { @SerialName("off") OFF, @SerialName("light") LIGHT, @SerialName("normal") NORMAL, @SerialName("strong") STRONG }

@Serializable
enum class SendMode { @SerialName("queue") QUEUE, @SerialName("steer") STEER }

@Serializable
enum class PermissionPreset { @SerialName("ask") ASK, @SerialName("workspace") WORKSPACE, @SerialName("full") FULL }

@Serializable
enum class TextSize { @SerialName("sm") SMALL, @SerialName("md") MEDIUM, @SerialName("lg") LARGE, @SerialName("xl") XLARGE }

@Serializable
enum class Density { @SerialName("compact") COMPACT, @SerialName("balanced") BALANCED, @SerialName("roomy") ROOMY }

@Serializable
enum class Language { @SerialName("system") SYSTEM, @SerialName("zh") CHINESE, @SerialName("en") ENGLISH }

/**
 * Everything the watch remembers about *how* it looks and behaves.
 *
 * Persisted as one JSON blob in private SharedPreferences, so a process death,
 * a force stop or a watch reboot restores the exact UI the user built.
 */
@Serializable
data class WearSettings(
    // Appearance
    val themeMode: ThemeMode = ThemeMode.DARK,
    val accent: Accent = Accent.DEEPSEEK,
    val paletteFollowsWallpaper: Boolean = false,
    val textSize: TextSize = TextSize.MEDIUM,
    val density: Density = Density.BALANCED,
    val expressiveMotion: Boolean = true,
    /** Brighter foreground and outlines: helps read the UI in sunlight or on dim panels. */
    val highContrast: Boolean = false,
    /** Last model picked on this watch, so the sheet opens on the model actually in use. */
    val lastModelProvider: String = "",
    val lastModel: String = "",
    val lastEffort: String? = null,
    val cornerStyle: Int = 1,
    val showTimeText: Boolean = true,
    val showScrollIndicator: Boolean = true,
    val language: Language = Language.SYSTEM,
    val showIcons: Boolean = true,
    /** Render assistant answers with the built-in Markdown renderer. */
    val markdown: Boolean = true,
    /** Fan/fisheye scaling of the round-screen list: edge items shrink and drift inward. */
    val fanListEffect: Boolean = true,

    // Chat
    val bubbleStyle: BubbleStyle = BubbleStyle.SOFT,
    val showTimestamps: Boolean = true,
    val showReasoning: Boolean = true,
    val showToolCalls: Boolean = true,
    val showToolOutput: Boolean = false,
    /** Token / cache / context meter under the chat header. */
    val showUsageBar: Boolean = true,
    val showContextRows: Boolean = false,
    val compactStreaming: Boolean = true,
    val sendMode: SendMode = SendMode.QUEUE,
    val quickPrompts: List<String> = emptyList(),
    val autoScrollToLatest: Boolean = true,
    val historyPageSize: Int = 40,

    // Feedback and power
    val haptics: HapticsLevel = HapticsLevel.NORMAL,
    val hapticOnStreamStart: Boolean = false,
    val hapticOnApproval: Boolean = true,
    val ambientMode: Boolean = true,
    val hideContentInAmbient: Boolean = true,
    val keepScreenOnWhileRunning: Boolean = false,

    // Connection
    val autoReconnect: Boolean = true,
    val connectionToasts: Boolean = true,
    val defaultPermission: PermissionPreset = PermissionPreset.ASK,
    val restoreLastSession: Boolean = true,
    /** Show subagent/side sessions in the session list (off by default: they are noise). */
    val showNestedSessions: Boolean = false,
    /** Show title-less sessions that never received a message (they pile up on the desktop). */
    val showEmptySessions: Boolean = false,
    /**
     * Pinned session ids, kept here because the Host's `session/list` does not carry pin state:
     * without a local copy every restart would silently drop the pins the user set.
     */
    val pinnedIds: Set<String> = emptySet(),
    /** Unsent composer text per session (or "pending" for a draft chat), kept across app restarts. */
    val drafts: Map<String, String> = emptyMap(),

    // Alerts (background watcher)
    val alertsEnabled: Boolean = true,
    val alertOnlyWhenBackground: Boolean = true,
    /** Minutes between cheap status polls when the socket is not carrying events. */
    val alertPollMinutes: Int = 3,
    /** Keep the relay socket alive and reconnect by itself (foreground service). */
    val resilientConnection: Boolean = true,

    // Diagnostics
    val showWireDiagnostics: Boolean = false,
    val demoMode: Boolean = false,
)

class SettingsStore(context: Context) {

    private val preferences: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<WearSettings> = _settings.asStateFlow()

    val current: WearSettings get() = _settings.value

    fun update(transform: (WearSettings) -> WearSettings) {
        val next = transform(_settings.value).coerce()
        _settings.value = next
        preferences.edit().putString(KEY_SETTINGS, json.encodeToString(WearSettings.serializer(), next)).apply()
    }

    fun resetAll() {
        update { WearSettings() }
    }

    private fun load(): WearSettings {
        val raw = preferences.getString(KEY_SETTINGS, null) ?: return WearSettings()
        return runCatching { json.decodeFromString(WearSettings.serializer(), raw) }.getOrElse { WearSettings() }.coerce()
    }

    /** Keeps externally-supplied values inside the ranges the UI can render. */
    private fun WearSettings.coerce(): WearSettings = copy(
        cornerStyle = cornerStyle.coerceIn(0, 2),
        historyPageSize = historyPageSize.coerceIn(10, 100),
        alertPollMinutes = alertPollMinutes.coerceIn(1, 30),
    )

    companion object {
        private const val PREFS_NAME = "dsh_wear_settings"
        private const val KEY_SETTINGS = "settings_v1"
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
    }
}
