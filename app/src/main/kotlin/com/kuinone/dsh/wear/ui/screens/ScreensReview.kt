package com.kuinone.dsh.wear.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.kuinone.dsh.wear.DshWearApp
import com.kuinone.dsh.wear.R
import com.kuinone.dsh.wear.data.DshClient
import com.kuinone.dsh.wear.ui.ActionRow
import com.kuinone.dsh.wear.ui.DshScreen
import com.kuinone.dsh.wear.ui.EmptyHint
import com.kuinone.dsh.wear.ui.ErrorBanner
import com.kuinone.dsh.wear.ui.Loading
import com.kuinone.dsh.wear.ui.PageHeader
import com.kuinone.dsh.wear.ui.Panel
import com.kuinone.dsh.wear.ui.Routes
import kotlinx.coroutines.launch

/**
 * 审阅: what the last turn actually changed, as a git-style list.
 *
 * Only names and `+n / -n` counts are shown — a diff body is unreadable on a 400 px round screen, and
 * the host caps diffs at 256 KiB anyway.
 */
@Composable
fun ChangesPage(
    app: DshWearApp,
    nav: NavHostController,
    sessionId: String,
    listState: ScalingLazyListState = rememberScalingLazyListState(),
    compact: Boolean = false,
) {
    val settings by app.settingsStore.settings.collectAsStateWithLifecycle()
    val demo = app.demoActive(settings)
    val scope = rememberCoroutineScope()
    var files by remember(sessionId) { mutableStateOf<List<DshClient.ChangeEntry>>(emptyList()) }
    var branch by remember(sessionId) { mutableStateOf<String?>(null) }
    var loaded by remember(sessionId) { mutableStateOf(false) }
    var error by remember(sessionId) { mutableStateOf<String?>(null) }
    var loading by remember(sessionId) { mutableStateOf(!demo) }
    var reloadKey by remember(sessionId) { mutableStateOf(0) }

    LaunchedEffect(sessionId, reloadKey) {
        if (demo) {
            files = Demo.gitStatus().files.map { DshClient.ChangeEntry(it.path, it.status, it.additions, it.deletions) }
            branch = Demo.gitStatus().branch
            loaded = true
            loading = false
            return@LaunchedEffect
        }
        loading = true
        error = null
        // The change feed is the remotely exposed source; git status is the legacy fallback and is
        // mostly rejected on modern Hosts, so its failure is only reported alongside the first one.
        app.client.changes(sessionId)
            .onSuccess { list -> files = list; loaded = true }
            .onFailure { first ->
                app.client.gitStatus(sessionId)
                    .onSuccess { status ->
                        files = status.files.map { DshClient.ChangeEntry(it.path, it.status, it.additions, it.deletions) }
                        branch = status.branch
                        loaded = true
                    }
                    .onFailure { second ->
                        error = app.friendlyError(first) + "；" + app.friendlyError(second)
                    }
            }
        loading = false
    }

    DshScreen(listState, autoCenter = false) {
        if (!compact) item { PageHeader(if (branch != null) "审阅 · 分支 " + branch else "审阅 · 工作区改动") }
        if (error != null) item { ErrorBanner(error!!) }
        if (loading) item { Loading("正在读取改动") }
        if (!loading && error == null) {
            if (!loaded) {
                item { EmptyHint("还没有读到改动。点下面的「重新读取」。") }
            } else if (files.isEmpty()) {
                item { EmptyHint("工作区是干净的：最新回合没有留下未提交的改动。") }
            } else {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "变更文件 " + files.size,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "刷新",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                items(files.size) { index ->
                    val file = files[index]
                    FileChangeRow(file = file, onClick = {
                        com.kuinone.dsh.wear.ui.NavArgs.filePath = file.path
                        nav.navigate(Routes.file(sessionId))
                    })
                }
            }
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_refresh,
                label = "重新读取",
                secondary = "订阅工作区变更并重新读取",
                onClick = { reloadKey += 1 },
            )
        }
    }
}

/** `M src/App.kt   +12 -3` — status glyph, path, and a coloured diff count. */
@Composable
private fun FileChangeRow(file: DshClient.ChangeEntry, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val added = file.additions ?: 0
    val removed = file.deletions ?: 0
    val glyph = when (file.status) {
        "added", "untracked" -> "A"
        "deleted" -> "D"
        "renamed" -> "R"
        "copied" -> "C"
        "unmerged" -> "U"
        else -> "M"
    }
    val glyphColor = when (file.status) {
        "added", "untracked" -> scheme.primary
        "deleted" -> scheme.error
        else -> scheme.tertiary
    }
    Panel(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = glyph, style = MaterialTheme.typography.labelSmall, color = glyphColor)
            Text(
                text = file.path,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "+" + added + " -" + removed,
                style = MaterialTheme.typography.labelSmall,
                color = if (removed > 0) scheme.tertiary else scheme.onSurfaceVariant,
                textAlign = TextAlign.End,
            )
        }
    }
}

/** 工具: the pages that used to hide behind two menu rows, one swipe further than 审阅. */
@Composable
fun ToolsPage(
    app: DshWearApp,
    nav: NavHostController,
    sessionId: String,
    listState: ScalingLazyListState = rememberScalingLazyListState(),
    compact: Boolean = false,
) {
    DshScreen(listState, autoCenter = false) {
        if (!compact) item { PageHeader("工具 · 文件、命令与会话操作") }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_folder,
                label = "工作区文件",
                secondary = "浏览、读取、查看产物",
                onClick = { nav.navigate(Routes.files(sessionId)) },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_terminal,
                label = "命令",
                secondary = "斜杠命令与 /compact",
                onClick = { nav.navigate(Routes.commands(sessionId)) },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_history,
                label = "连接日志",
                secondary = "重连与心跳记录",
                onClick = { nav.navigate(Routes.LOG) },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_edit,
                label = "重命名",
                secondary = "改这个会话的标题",
                onClick = {
                    nav.navigate(Routes.rename(sessionId))
                },
            )
        }
    }
}
