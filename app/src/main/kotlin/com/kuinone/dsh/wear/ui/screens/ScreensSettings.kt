package com.kuinone.dsh.wear.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.SwitchButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.wear.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.wear.compose.material3.Card
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.kuinone.dsh.wear.DshWearApp
import com.kuinone.dsh.wear.R
import com.kuinone.dsh.wear.service.AlertControl
import com.kuinone.dsh.wear.data.Accent
import com.kuinone.dsh.wear.data.BubbleStyle
import com.kuinone.dsh.wear.data.Density
import com.kuinone.dsh.wear.data.HapticsLevel
import com.kuinone.dsh.wear.data.Language
import com.kuinone.dsh.wear.data.PermissionPreset
import com.kuinone.dsh.wear.data.SendMode
import com.kuinone.dsh.wear.data.TextSize
import com.kuinone.dsh.wear.data.ThemeMode
import com.kuinone.dsh.wear.data.WearSettings
import com.kuinone.dsh.wear.ui.ActionRow
import com.kuinone.dsh.wear.ui.DshScreen
import com.kuinone.dsh.wear.ui.EmptyHint
import com.kuinone.dsh.wear.ui.PageHeader
import com.kuinone.dsh.wear.ui.PrimaryAction
import com.kuinone.dsh.wear.ui.Routes
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

/** A row that cycles through a list of options on tap — the fastest control on a small screen. */
@Composable
private fun <T> CycleRow(
    icon: Int,
    label: String,
    value: T,
    options: List<T>,
    render: (T) -> String,
    onChange: (T) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    ActionRow(
        icon = icon,
        label = label,
        trailing = render(value),
        onClick = {
            val index = options.indexOf(value)
            val next = options[if (index < 0) 0 else (index + 1) % options.size]
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onChange(next)
        },
    )
}

/** M3 Expressive switch: 34x20 track, 16dp thumb that springs across when toggled. */
@Composable
private fun DshSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val travel by animateDpAsState(
        targetValue = if (checked) 14.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow),
        label = "switch-thumb",
    )
    Box(
        modifier = Modifier
            .size(width = 34.dp, height = 20.dp)
            .clip(RoundedCornerShape(50))
            .background(if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable { onCheckedChange(!checked) }
            .padding(2.dp),
    ) {
        Box(
            modifier = Modifier
                .offset(x = travel)
                .size(16.dp)
                .clip(CircleShape)
                .background(if (checked) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant),
        )
    }
}

@Composable
private fun ToggleRow(
    icon: Int,
    label: String,
    value: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    // A Material switch (with its own thumb animation) reads faster than the word 开/关.
    Card(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onChange(!value)
        },
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.size(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            DshSwitch(checked = value, onCheckedChange = { onChange(it) })
        }
    }
}

@Composable
fun SettingsScreen(app: DshWearApp, nav: NavHostController) {
    val status by app.client.status.collectAsStateWithLifecycle()
    val settings by app.settingsStore.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    DshScreen {
        item { PageHeader("设置") }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_palette,
                label = "界面",
                secondary = "主题、强调色、字号、动效",
                onClick = { nav.navigate(Routes.APPEARANCE) },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_content_copy,
                label = "导出登录凭据",
                secondary = "复制到剪贴板，供测试或迁移使用",
                onClick = { nav.navigate(Routes.EXPORT) },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_tune,
                label = "行为",
                secondary = "发送方式、显示内容、触感",
                onClick = { nav.navigate(Routes.BEHAVIOUR) },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_wifi,
                label = "连接",
                secondary = status.serverUrl,
                onClick = { nav.navigate(Routes.CONNECTION) },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_info,
                label = "关于与诊断",
                onClick = { nav.navigate(Routes.ABOUT) },
            )
        }
    }
}

@Composable
fun AppearanceScreen(app: DshWearApp, nav: NavHostController) {
    val settings by app.settingsStore.settings.collectAsStateWithLifecycle()
    DshScreen {
        item { PageHeader("界面") }
        item {
            CycleRow(R.drawable.ic_m3_dark_mode, "主题", settings.themeMode, ThemeMode.entries, {
                when (it) {
                    ThemeMode.SYSTEM -> "跟随系统"
                    ThemeMode.DARK -> "深色"
                    ThemeMode.LIGHT -> "浅色"
                }
            }) { v -> app.settingsStore.update { s -> s.copy(themeMode = v) } }
        }
        item {
            CycleRow(R.drawable.ic_m3_palette, "强调色", settings.accent, Accent.entries, {
                when (it) {
                    Accent.AZURE -> "天蓝"
                    Accent.DEEPSEEK -> "深蓝"
                    Accent.EMERALD -> "翡翠"
                    Accent.VIOLET -> "紫罗兰"
                    Accent.AMBER -> "琥珀"
                    Accent.GRAPHITE -> "石墨"
                }
            }) { v -> app.settingsStore.update { s -> s.copy(accent = v) } }
        }
        item {
            CycleRow(R.drawable.ic_m3_format_size, "字号", settings.textSize, TextSize.entries, {
                when (it) {
                    TextSize.SMALL -> "小"
                    TextSize.MEDIUM -> "中"
                    TextSize.LARGE -> "大"
                    TextSize.XLARGE -> "特大"
                }
            }) { v -> app.settingsStore.update { s -> s.copy(textSize = v) } }
        }
        item {
            CycleRow(R.drawable.ic_m3_compress, "行距密度", settings.density, Density.entries, {
                when (it) {
                    Density.COMPACT -> "紧凑"
                    Density.BALANCED -> "均衡"
                    Density.ROOMY -> "宽松"
                }
            }) { v -> app.settingsStore.update { s -> s.copy(density = v) } }
        }
        item {
            CycleRow(R.drawable.ic_m3_animation, "圆角", settings.cornerStyle, listOf(0, 1, 2), {
                when (it) {
                    0 -> "小"
                    1 -> "中"
                    else -> "大"
                }
            }) { v -> app.settingsStore.update { s -> s.copy(cornerStyle = v) } }
        }
        item {
            CycleRow(R.drawable.ic_m3_chat, "气泡样式", settings.bubbleStyle, BubbleStyle.entries, {
                when (it) {
                    BubbleStyle.SOFT -> "柔和"
                    BubbleStyle.TINTED -> "着色"
                    BubbleStyle.SOLID -> "实心"
                    BubbleStyle.MINIMAL -> "极简"
                }
            }) { v -> app.settingsStore.update { s -> s.copy(bubbleStyle = v) } }
        }
        item {
            CycleRow(R.drawable.ic_m3_language, "语言", settings.language, Language.entries, {
                when (it) {
                    Language.SYSTEM -> "跟随系统"
                    Language.CHINESE -> "中文"
                    Language.ENGLISH -> "English"
                }
            }) { v -> app.settingsStore.update { s -> s.copy(language = v) } }
        }
        item {
            ToggleRow(R.drawable.ic_m3_animation, "圆屏列表缩放", settings.fanListEffect) {
                app.settingsStore.update { s -> s.copy(fanListEffect = it) }
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_palette, "高对比度", settings.highContrast) {
                app.settingsStore.update { s -> s.copy(highContrast = it) }
            }
            ToggleRow(R.drawable.ic_m3_animation, "M3 富有表现力动效", settings.expressiveMotion) {
                app.settingsStore.update { s -> s.copy(expressiveMotion = it) }
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_schedule, "显示顶部时间", settings.showTimeText) {
                app.settingsStore.update { s -> s.copy(showTimeText = it) }
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_visibility, "显示滚动指示条", settings.showScrollIndicator) {
                app.settingsStore.update { s -> s.copy(showScrollIndicator = it) }
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_extension, "显示功能图标", settings.showIcons) {
                app.settingsStore.update { s -> s.copy(showIcons = it) }
            }
        }
        item {
            ActionRow(icon = R.drawable.ic_m3_refresh, label = "恢复界面默认设置") {
                app.settingsStore.update { s ->
                    s.copy(
                        themeMode = WearSettings().themeMode,
                        accent = WearSettings().accent,
                        textSize = WearSettings().textSize,
                        density = WearSettings().density,
                        cornerStyle = WearSettings().cornerStyle,
                        bubbleStyle = WearSettings().bubbleStyle,
                        expressiveMotion = WearSettings().expressiveMotion,
                        fanListEffect = WearSettings().fanListEffect,
                        showTimeText = WearSettings().showTimeText,
                        showScrollIndicator = WearSettings().showScrollIndicator,
                        showIcons = WearSettings().showIcons,
                    )
                }
            }
        }
    }
}

@Composable
fun BehaviourScreen(app: DshWearApp, nav: NavHostController) {
    val settings by app.settingsStore.settings.collectAsStateWithLifecycle()
    DshScreen {
        item { PageHeader("行为") }
        item {
            CycleRow(R.drawable.ic_m3_send, "发送方式", settings.sendMode, SendMode.entries, {
                if (it == SendMode.STEER) "追加指令" else "排队"
            }) { v -> app.settingsStore.update { s -> s.copy(sendMode = v) } }
        }
        item {
            CycleRow(R.drawable.ic_m3_vibration, "触感反馈", settings.haptics, HapticsLevel.entries, {
                when (it) {
                    HapticsLevel.OFF -> "关闭"
                    HapticsLevel.LIGHT -> "轻"
                    HapticsLevel.NORMAL -> "中"
                    HapticsLevel.STRONG -> "强"
                }
            }) { v -> app.settingsStore.update { s -> s.copy(haptics = v) } }
        }
        item {
            CycleRow(R.drawable.ic_m3_history, "每次加载消息数", settings.historyPageSize, listOf(20, 30, 50, 80), {
                "$it 条"
            }) { v -> app.settingsStore.update { s -> s.copy(historyPageSize = v) } }
        }
        item {
            ToggleRow(R.drawable.ic_m3_folder, "显示空会话", settings.showEmptySessions) {
                app.settingsStore.update { s -> s.copy(showEmptySessions = it) }
            }
            ToggleRow(R.drawable.ic_m3_more_vert, "显示思考过程", settings.showReasoning) {
                app.settingsStore.update { s -> s.copy(showReasoning = it) }
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_terminal, "显示工具调用", settings.showToolCalls) {
                app.settingsStore.update { s -> s.copy(showToolCalls = it) }
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_description, "显示系统上下文", settings.showContextRows) {
                app.settingsStore.update { s -> s.copy(showContextRows = it) }
            }
        }
        item {
        }
        item {
            ToggleRow(R.drawable.ic_m3_sync, "自动回到最新消息", settings.autoScrollToLatest) {
                app.settingsStore.update { s -> s.copy(autoScrollToLatest = it) }
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_schedule, "微光模式隐藏内容", settings.hideContentInAmbient) {
                app.settingsStore.update { s -> s.copy(hideContentInAmbient = it) }
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_settings_ethernet, "启动时自动连接", settings.autoReconnect) {
                app.settingsStore.update { s -> s.copy(autoReconnect = it) }
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_description, "Markdown 渲染", settings.markdown) {
                app.settingsStore.update { s -> s.copy(markdown = it) }
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_animation, "显示用量条", settings.showUsageBar) {
                app.settingsStore.update { s -> s.copy(showUsageBar = it) }
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_extension, "显示子 agent 会话", settings.showNestedSessions) {
                app.settingsStore.update { s -> s.copy(showNestedSessions = it) }
            }
        }
        item { PageHeader("通知与保活") }
        item {
            ToggleRow(R.drawable.ic_m3_notifications, "任务完成提醒", settings.alertsEnabled) { enabled ->
                app.settingsStore.update { s -> s.copy(alertsEnabled = enabled) }
                if (enabled) AlertControl.start(app) else AlertControl.stop(app)
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_visibility, "仅后台时提醒", settings.alertOnlyWhenBackground) {
                app.settingsStore.update { s -> s.copy(alertOnlyWhenBackground = it) }
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_sync, "后台保持连接", settings.resilientConnection) {
                app.settingsStore.update { s -> s.copy(resilientConnection = it) }
                if (settings.alertsEnabled) {
                    if (it) AlertControl.start(app) else AlertControl.stop(app)
                }
            }
        }
        item {
            CycleRow(R.drawable.ic_m3_schedule, "空闲轮询", settings.alertPollMinutes, listOf(1, 2, 3, 5, 10, 15), {
                "$it 分钟"
            }) { v -> app.settingsStore.update { s -> s.copy(alertPollMinutes = v) } }
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_battery_saver,
                label = "后台保活",
                secondary = com.kuinone.dsh.wear.service.KeepAlive.describe(app) + " · 点按重启守护服务",
                onClick = { AlertControl.start(app) },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_power_settings_new,
                label = "电池优化白名单",
                secondary = "系统允许时申请豁免；Wear OS 2 常不提供该界面，保活靠精确闹钟",
                onClick = { AlertControl.requestBatteryExemption(app) },
            )
        }
    }
}

@Composable
fun ConnectionScreen(app: DshWearApp, nav: NavHostController) {
    val stored by app.identityStore.state.collectAsStateWithLifecycle()
    val status by app.client.status.collectAsStateWithLifecycle()
    var confirmSignOut by remember { mutableStateOf(false) }

    DshScreen {
        item { PageHeader("连接") }
        item { ActionRow(icon = R.drawable.ic_m3_settings_ethernet, label = "服务器", secondary = stored.serverUrl ?: "未设置", onClick = { nav.navigate(Routes.SERVER) }) }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_computer,
                label = "当前电脑",
                secondary = stored.host?.hostName ?: "未配对",
                trailing = if (status.phase == com.kuinone.dsh.wear.data.DshClient.Phase.ONLINE) "在线" else null,
                onClick = { nav.navigate(Routes.DEVICES) },
            )
        }
        item { ActionRow(icon = R.drawable.ic_m3_shield, label = "主机指纹", secondary = stored.host?.fingerprint ?: "—", enabled = false, onClick = {}) }
        item { ActionRow(icon = R.drawable.ic_m3_qr_code_scanner, label = "重新扫码配对", onClick = { nav.navigate(Routes.SCAN) }) }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_refresh,
                label = "重新连接",
                onClick = { app.client.disconnect(); app.client.connect() },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_logout,
                label = if (confirmSignOut) "再点一次确认退出" else "退出登录",
                onClick = {
                    if (confirmSignOut) {
                        app.client.disconnect()
                        app.identityStore.factoryReset()
                        nav.navigate(Routes.WELCOME) { popUpTo(0) }
                    } else {
                        confirmSignOut = true
                    }
                },
            )
        }
    }
}

@Composable
fun AboutScreen(app: DshWearApp, nav: NavHostController) {
    val settings by app.settingsStore.settings.collectAsStateWithLifecycle()
    val stored by app.identityStore.state.collectAsStateWithLifecycle()
    val version = remember {
        runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "1.0.0"
    }
    DshScreen {
        item { PageHeader("关于") }
        item { EmptyHint("DSH Remote for Wear OS · 远程操控电脑上的 DeepSeekRuntime") }
        item { ActionRow(icon = R.drawable.ic_m3_info, label = "版本", secondary = "$version (API ${Build.VERSION.SDK_INT})", enabled = false, onClick = {}) }
        item { ActionRow(icon = R.drawable.ic_m3_smartphone, label = "本机设备名", secondary = stored.identity?.deviceName ?: "未生成", enabled = false, onClick = {}) }
        item { ActionRow(icon = R.drawable.ic_m3_shield, label = "本机密钥", secondary = stored.identity?.publicKey?.take(12)?.plus("…") ?: "—", enabled = false, onClick = {}) }
        item {
            ToggleRow(R.drawable.ic_m3_monitoring, "显示传输诊断", settings.showWireDiagnostics) {
                app.settingsStore.update { s -> s.copy(showWireDiagnostics = it) }
            }
        }
        item {
            ToggleRow(R.drawable.ic_m3_visibility, "预览模式（示例数据）", settings.demoMode) {
                app.settingsStore.update { s -> s.copy(demoMode = it) }
            }
        }
        if (settings.showWireDiagnostics) {
            item {
                Text(
                    text = app.client.diagnostics(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Left,
                )
            }
        }
        item {
            PrimaryAction(icon = R.drawable.ic_m3_refresh, label = "全部设置恢复默认") {
                app.settingsStore.resetAll()
            }
        }
    }
}

@Composable
fun ModelsScreen(app: DshWearApp, nav: NavHostController, sessionId: String) {
    val liveCatalog by app.client.catalog.collectAsStateWithLifecycle()
    val selected by app.client.selectedModel.collectAsStateWithLifecycle()
    val settings by app.settingsStore.settings.collectAsStateWithLifecycle()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val demo = app.demoActive(settings)
    val catalog = if (demo && liveCatalog.isEmpty()) Demo.catalog() else liveCatalog

    DshScreen {
        item { PageHeader("模型与权限") }
        if (error != null) item { com.kuinone.dsh.wear.ui.ErrorBanner(error!!) }
        if (catalog.isEmpty()) item { com.kuinone.dsh.wear.ui.EmptyHint("电脑没有上报可选模型，先等连接稳定再进来。") }
        items(catalog, key = { o -> "${o.provider}/${o.model}/${o.reasoningEffort}" }) { option ->
            ActionRow(
                icon = R.drawable.ic_m3_animation,
                label = listOfNotNull(option.label ?: option.model, option.effortLabel).joinToString(" · "),
                secondary = option.providerLabel ?: option.provider,
                trailing = if (selected != null && selected?.provider == option.provider &&
                    selected?.model == option.model &&
                    (option.reasoningEffort == null || selected?.reasoningEffort == option.reasoningEffort)
                ) "当前" else null,
                enabled = !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        runCatching { app.client.selectModel(option, sessionId) }
                            .onFailure { error = app.friendlyError(it) }
                        busy = false
                        nav.popBackStack()
                    }
                },
            )
        }
        item { com.kuinone.dsh.wear.ui.PageHeader("执行权限") }
        items(PermissionPreset.entries.toList()) { preset ->
            ActionRow(
                icon = R.drawable.ic_m3_shield,
                label = when (preset) {
                    PermissionPreset.ASK -> "每次询问"
                    PermissionPreset.WORKSPACE -> "允许改工作区"
                    PermissionPreset.FULL -> "完全权限"
                },
                trailing = if (settings.defaultPermission == preset) "默认" else null,
                onClick = {
                    scope.launch {
                        runCatching { app.client.selectPermissionPreset(sessionId, preset.name.lowercase()) }
                            .onFailure { error = app.friendlyError(it) }
                        app.settingsStore.update { s -> s.copy(defaultPermission = preset) }
                    }
                },
            )
        }
    }
}
