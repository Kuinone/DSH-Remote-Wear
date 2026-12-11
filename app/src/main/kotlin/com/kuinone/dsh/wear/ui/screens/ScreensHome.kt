package com.kuinone.dsh.wear.ui.screens

import android.app.Activity
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.CompactButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.kuinone.dsh.protocol.ChatReducer
import com.kuinone.dsh.wear.DshWearApp
import com.kuinone.dsh.wear.R
import com.kuinone.dsh.wear.data.DshClient
import com.kuinone.dsh.wear.data.ModelOption
import com.kuinone.dsh.wear.data.SendMode
import com.kuinone.dsh.wear.data.SessionRow
import com.kuinone.dsh.wear.data.Workspace
import com.kuinone.dsh.wear.data.visibleSessions
import com.kuinone.dsh.wear.ui.ActionRow
import com.kuinone.dsh.wear.ui.ButtonLabel
import com.kuinone.dsh.wear.ui.DshChip
import com.kuinone.dsh.wear.ui.DshScreen
import com.kuinone.dsh.wear.ui.EmptyHint
import com.kuinone.dsh.wear.ui.ErrorBanner
import com.kuinone.dsh.wear.ui.Loading
import com.kuinone.dsh.wear.ui.MarkdownText
import com.kuinone.dsh.wear.ui.PageHeader
import com.kuinone.dsh.wear.ui.NavArgs
import com.kuinone.dsh.wear.ui.Panel
import com.kuinone.dsh.wear.ui.PillTone
import com.kuinone.dsh.wear.ui.PrimaryAction
import com.kuinone.dsh.wear.ui.Routes
import com.kuinone.dsh.wear.ui.StatusPill
import com.kuinone.dsh.wear.ui.UsageBar
import com.kuinone.dsh.wear.ui.tightStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange

@Composable
fun HomeScreen(app: DshWearApp, nav: NavHostController) {
    val liveStatus by app.client.status.collectAsStateWithLifecycle()
    val liveSessions by app.client.sessions.collectAsStateWithLifecycle()
    val settings by app.settingsStore.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val demo = app.demoActive(settings) && liveStatus.phase != DshClient.Phase.ONLINE
    val status = if (demo) Demo.status() else liveStatus
    val sessions = if (demo) Demo.sessions() else liveSessions.visibleSessions(settings)
    val connected = status.phase == DshClient.Phase.ONLINE

    DshScreen {
        item { PageHeader("DSH") }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    StatusPill(
                        text = when (status.phase) {
                            DshClient.Phase.ONLINE -> status.hostName ?: "已连接"
                            DshClient.Phase.CONNECTING -> "正在连接…"
                            DshClient.Phase.FAILED -> "连接失败"
                            DshClient.Phase.OFFLINE -> "离线"
                            DshClient.Phase.UNPAIRED -> "未配对"
                        },
                        tone = when (status.phase) {
                            DshClient.Phase.ONLINE -> PillTone.Live
                            DshClient.Phase.FAILED -> PillTone.Error
                            DshClient.Phase.CONNECTING -> PillTone.Warn
                            else -> PillTone.Neutral
                        },
                    )
                    if (status.message != null) {
                        Text(
                            text = status.message!!,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (connected) {
                        Text(
                            text = "${sessions.count { it.running }} 个会话运行中 · 共 ${sessions.size} 个",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        if (status.phase == DshClient.Phase.FAILED || status.phase == DshClient.Phase.OFFLINE) {
            item {
                ActionRow(
                    icon = R.drawable.ic_m3_refresh,
                    label = "重新连接",
                    secondary = if (status.phase == DshClient.Phase.FAILED) "上次失败：${status.message ?: "未知原因"}" else null,
                    onClick = { app.client.connect() },
                )
            }
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_chat,
                label = "会话",
                trailing = sessions.size.toString(),
                enabled = connected,
                onClick = { nav.navigate(Routes.SESSIONS) },
            )
        }
        if (sessions.isNotEmpty()) {
            item {
                val latest = sessions.first()
                ActionRow(
                    icon = R.drawable.ic_m3_history,
                    label = latest.title.ifBlank { "最近的会话" },
                    secondary = "继续上次的对话",
                    enabled = connected,
                    onClick = { nav.navigate(Routes.chat(latest.sessionId)) },
                )
            }
        }
        item {
            ActionRow(
                icon = if (connected) R.drawable.ic_m3_power_settings_new else R.drawable.ic_m3_sync,
                label = if (connected) "断开连接" else "连接电脑",
                secondary = app.client.baseUrl(),
                onClick = {
                    if (connected) app.client.disconnect() else app.client.connect()
                },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_tune,
                label = "设置",
                onClick = { nav.navigate(Routes.SETTINGS) },
            )
        }
    }
}

@Composable
fun SessionsScreen(app: DshWearApp, nav: NavHostController) {
    val settings by app.settingsStore.settings.collectAsStateWithLifecycle()
    val status by app.client.status.collectAsStateWithLifecycle()
    val live by app.client.sessions.collectAsStateWithLifecycle()
    val archived by app.client.archived.collectAsStateWithLifecycle()
    val pinned by app.client.pinned.collectAsStateWithLifecycle()
    val workspaces by app.client.workspaces.collectAsStateWithLifecycle()
    var showArchived by remember { mutableStateOf(false) }
    var actionsFor by remember { mutableStateOf<SessionRow?>(null) }
    var workspaceActionsFor by remember { mutableStateOf<WorkspaceGroup?>(null) }
    // Collapse state lives on the Application so returning from a session keeps the list's shape.
    val collapsed = app.workspaceCollapsed
    val demo = app.demoActive(settings)
    val sessions = if (demo) Demo.sessions() else live

    LaunchedEffect(Unit) {
        if (status.phase == DshClient.Phase.ONLINE) app.client.refreshSessions()
    }

    val visible = remember(sessions, settings, archived, showArchived, pinned) {
        sessions
            .filter { if (showArchived) true else it.sessionId !in archived }
            .visibleSessions(settings)
    }
    val groups = remember(visible, workspaces, pinned, demo) {
        buildWorkspaceGroups(visible, workspaces, pinned)
    }

    DshScreen {
        item { PageHeader("会话") }
        if (sessions.isEmpty()) item { EmptyHint("还没有会话。点工作区标题旁的 ＋ 新建，或先在电脑上开一个。") }
        groups.forEach { group ->
            item(key = "ws:" + group.key) {
                WorkspaceHeaderRow(
                    group = group,
                    collapsed = collapsed[group.key] == true,
                    onToggle = { collapsed[group.key] = collapsed[group.key] != true },
                    onCreate = { openDraft(app, nav, group) },
                    onLongClick = { workspaceActionsFor = group },
                )
            }
            if (collapsed[group.key] != true) {
                items(group.rows, key = { it.sessionId }) { row ->
                    // Nested rows sit inset from the workspace title bar: the folder header is the
                    // widest pill on screen, its conversations read as children.
                    Box(Modifier.fillMaxWidth().padding(start = 6.dp, end = 10.dp)) {
                    ActionRow(
                        icon = when {
                            row.sessionId in pinned -> R.drawable.ic_m3_bookmark
                            row.running -> R.drawable.ic_m3_animation
                            else -> R.drawable.ic_m3_chat
                        },
                        label = row.title.ifBlank { "未命名会话" },
                        secondary = row.preset,
                        onLongClick = { actionsFor = row },
                        onClick = { nav.navigate(Routes.chat(row.sessionId)) },
                    )
                    }
                }
            }
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_inventory_2,
                label = if (showArchived) "隐藏已归档" else "显示已归档",
                secondary = if (archived.isEmpty()) null else archived.size.toString() + " 个已归档",
                onClick = { showArchived = !showArchived },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_refresh,
                label = "刷新列表",
                onClick = { app.client.refreshSessions() },
            )
        }
    }

    val target = actionsFor
    if (target != null) {
        SessionActionsDialog(
            app = app,
            session = target,
            pinned = target.sessionId in pinned,
            archived = target.sessionId in archived,
            onDismiss = { actionsFor = null },
            onNavigate = { route ->
                actionsFor = null
                nav.navigate(route)
            },
        )
    }

    val workspace = workspaceActionsFor
    if (workspace != null) {
        WorkspaceActionsDialog(
            app = app,
            group = workspace,
            onDismiss = { workspaceActionsFor = null },
            onCreate = {
                workspaceActionsFor = null
                openDraft(app, nav, workspace)
            },
        )
    }
}

/**
 * Sessions grouped under the workspace they belong to.
 *
 * The Host's own workspace list is authoritative (it carries the title the desktop shows); sessions
 * the Host has not assigned to a workspace fall back to a group named after their folder.
 */
private data class WorkspaceGroup(
    val key: String,
    val label: String,
    val workspaceId: String?,
    val cwd: String?,
    val rows: List<SessionRow>,
)


@Composable
private fun SessionActionsDialog(
    app: DshWearApp,
    session: SessionRow,
    pinned: Boolean,
    archived: Boolean,
    onDismiss: () -> Unit,
    onNavigate: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    Dialog(onDismissRequest = onDismiss) {
        Panel(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(18.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = session.title.ifBlank { "未命名会话" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                )
                ActionRow(
                    icon = R.drawable.ic_m3_edit,
                    label = "重命名",
                    onClick = {
                        NavArgs.sessionTitle = session.title
                        onNavigate(Routes.rename(session.sessionId))
                    },
                )
                ActionRow(
                    icon = R.drawable.ic_m3_call_split,
                    label = "分叉会话",
                    secondary = "从当前消息处复制一条新分支",
                    onClick = {
                        scope.launch { app.client.forkSession(session.sessionId); app.client.refreshSessions() }
                        onDismiss()
                    },
                )
                ActionRow(
                    icon = if (archived) R.drawable.ic_m3_unarchive else R.drawable.ic_m3_archive,
                    label = if (archived) "取消归档" else "归档",
                    onClick = {
                        scope.launch { app.client.setArchived(session.sessionId, !archived) }
                        onDismiss()
                    },
                )
                ActionRow(
                    icon = R.drawable.ic_m3_bookmark,
                    label = if (pinned) "取消置顶" else "置顶",
                    onClick = {
                        scope.launch { app.client.setPinned(session.sessionId, !pinned) }
                        onDismiss()
                    },
                )
                ActionRow(
                    icon = R.drawable.ic_m3_folder_open,
                    label = "工作区文件",
                    onClick = { onNavigate(Routes.files(session.sessionId)) },
                )
                PrimaryAction(icon = R.drawable.ic_m3_close, label = "关闭", onClick = onDismiss)
            }
        }
    }
}

private fun buildWorkspaceGroups(
    rows: List<SessionRow>,
    workspaces: List<Workspace>,
    pinned: Set<String>,
): List<WorkspaceGroup> {
    val bySession = HashMap<String, Workspace>()
    workspaces.forEach { workspace -> workspace.sessionIds.forEach { bySession[it] = workspace } }
    val buckets = LinkedHashMap<String, MutableList<SessionRow>>()
    rows.forEach { row ->
        val workspace = bySession[row.sessionId]
            ?: workspaces.firstOrNull { row.cwd != null && it.path == row.cwd }
        val key = workspace?.id ?: "cwd:" + row.cwd.orEmpty()
        buckets.getOrPut(key) { mutableListOf() } += row
    }
    return buckets.map { (key, bucket) ->
        val workspace = workspaces.firstOrNull { it.id == key }
        val cwd = workspace?.path ?: bucket.first().cwd
        WorkspaceGroup(
            key = key,
            label = workspace?.label ?: folderName(cwd) ?: "其他",
            workspaceId = workspace?.id,
            cwd = cwd,
            rows = bucket.sortedWith(
                compareByDescending<SessionRow> { it.sessionId in pinned }.thenByDescending { it.updatedAt },
            ),
        )
    }.sortedWith(compareByDescending<WorkspaceGroup> { group -> group.rows.any { it.sessionId in pinned } })
}

private fun folderName(path: String?): String? {
    val trimmed = path?.trimEnd('/', '\\') ?: return null
    return trimmed.substringAfterLast('/').substringAfterLast('\\').ifBlank { null }
}

/** Opens a draft session: the Host session is created only when the first message is sent. */
private fun openDraft(app: DshWearApp, nav: NavHostController, group: WorkspaceGroup) {
    app.client.chat(DshClient.PENDING_ID, group.workspaceId, group.cwd)
    nav.navigate(Routes.chat(DshClient.PENDING_ID))
}

@Composable
private fun WorkspaceHeaderRow(
    group: WorkspaceGroup,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onCreate: () -> Unit,
    onLongClick: () -> Unit,
) {
    // Whole-row surface in the accent colour: the workspace is the folder's title bar,
    // the sessions underneath are narrower cards, so the hierarchy reads at a glance.
    Panel(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 1.dp),
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = RoundedCornerShape(50),
        onClick = onToggle,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(if (collapsed) R.drawable.ic_m3_chevron_right else R.drawable.ic_m3_expand_more),
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.onPrimary,
            )
            Icon(
                painter = painterResource(R.drawable.ic_m3_folder_open),
                contentDescription = null,
                modifier = Modifier.size(13.dp),
                tint = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(Modifier.size(6.dp))
            Text(
                text = group.label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimary,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onCreate, modifier = Modifier.size(24.dp)) {
                Icon(
                    painter = painterResource(R.drawable.ic_m3_add),
                    contentDescription = "在这个工作区新建会话",
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
            IconButton(onClick = onLongClick, modifier = Modifier.size(24.dp)) {
                Icon(
                    painter = painterResource(R.drawable.ic_m3_more_vert),
                    contentDescription = "工作区操作",
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f),
                )
            }
        }
    }
}

@Composable
private fun WorkspaceActionsDialog(
    app: DshWearApp,
    group: WorkspaceGroup,
    onDismiss: () -> Unit,
    onCreate: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var title by remember(group.key) { mutableStateOf(group.label) }
    var error by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Panel(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(18.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = group.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                )
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (renaming) {
                    Panel(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        BasicTextField(
                            value = title,
                            onValueChange = { title = it.take(60) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                    PrimaryAction(icon = R.drawable.ic_m3_check, label = "保存名称") {
                        scope.launch {
                            val id = group.workspaceId
                            if (id == null) {
                                error = "这个分组不是电脑上的工作区"
                                return@launch
                            }
                            app.client.renameWorkspace(id, title)
                                .onSuccess { onDismiss() }
                                .onFailure { error = it.message ?: "重命名失败" }
                        }
                    }
                } else {
                    ActionRow(
                        icon = R.drawable.ic_m3_note_add,
                        label = "新建会话",
                        secondary = "在这个工作区开一个会话",
                        onClick = onCreate,
                    )
                    ActionRow(
                        icon = R.drawable.ic_m3_edit,
                        label = "重命名工作区",
                        enabled = group.workspaceId != null,
                        onClick = { renaming = true },
                    )
                    ActionRow(
                        icon = R.drawable.ic_m3_delete,
                        label = if (confirmingDelete) "确认删除（含全部会话）" else "删除工作区",
                        secondary = if (group.workspaceId == null) "仅电脑上登记过的工作区可以删除" else "电脑上的项目目录与会话都会移除",
                        enabled = group.workspaceId != null,
                        onClick = {
                            val id = group.workspaceId ?: return@ActionRow
                            if (!confirmingDelete) {
                                confirmingDelete = true
                                return@ActionRow
                            }
                            scope.launch {
                                app.client.deleteWorkspace(id)
                                    .onSuccess { onDismiss() }
                                    .onFailure {
                                        error = it.message ?: "删除失败"
                                        confirmingDelete = false
                                    }
                            }
                        },
                    )
                }
                PrimaryAction(icon = R.drawable.ic_m3_close, label = "关闭", onClick = onDismiss)
            }
        }
    }
}

@Composable
fun ChatScreen(app: DshWearApp, nav: NavHostController, sessionId: String) {
    val chat = remember(sessionId) { app.client.chat(sessionId) }
    val state by chat.state.collectAsStateWithLifecycle()
    val settings by app.settingsStore.settings.collectAsStateWithLifecycle()
    val catalog by app.client.catalog.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val listState = rememberScalingLazyListState()
    val demo = app.demoActive(settings) && state.rows.isEmpty() && !chat.isPending
    val rows = if (demo) Demo.rows() else state.rows
    val running = if (demo) true else state.running
    val turns = if (demo) Demo.turns() else state.turns
    val expandedTurns = remember { mutableStateMapOf<Int, Boolean>() }
    var showModels by remember { mutableStateOf(false) }
    var showPermissions by remember { mutableStateOf(false) }
    // Selections live on the client so they survive leaving the chat screen: `remember` state is
    // dropped on every navigation, which is why the footer kept showing the defaults again.
    val sessionModels by app.client.sessionModel.collectAsStateWithLifecycle()
    val sessionPermissions by app.client.sessionPermission.collectAsStateWithLifecycle()
    val permissionOptions by app.client.permissionOptions.collectAsStateWithLifecycle()
    val currentModel = sessionModels[sessionId]
    // What the Host says this session runs on; when it says nothing, the catalogue default is still a
    // far better answer than "no model selected" on every row.
    val catalogDefault by app.client.selectedModel.collectAsStateWithLifecycle()
    val currentPermission = sessionPermissions[sessionId]
    val pager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { 4 })

    LaunchedEffect(sessionId) { chat.open() }
    LaunchedEffect(sessionId) { app.client.loadPermissionOptions() }
    val haptic = com.kuinone.dsh.wear.ui.rememberHaptics()
    LaunchedEffect(state.approval?.eventId) {
        if (state.approval != null) haptic(com.kuinone.dsh.wear.ui.Haptic.Approval)
    }
    LaunchedEffect(running) {
        if (running && settings.hapticOnStreamStart) haptic(com.kuinone.dsh.wear.ui.Haptic.Tick)
    }
    // Only follow the stream when the reader was already at the bottom: a refresh used to yank
    // the viewport back down while reading older turns.
    LaunchedEffect(state.rows.size, state.running) {
        if (!settings.autoScrollToLatest || state.rows.isEmpty()) return@LaunchedEffect
        val info = listState.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
        val atBottom = info.totalItemsCount == 0 || last >= info.totalItemsCount - 2
        if (atBottom) runCatching { listState.scrollToItem(Int.MAX_VALUE) }
    }

    val entries = remember(rows, turns, running, expandedTurns.toMap()) {
        buildChatEntries(rows, turns, running) { turn -> expandedTurns[turn] == true }
    }
    val usage = if (demo) Demo.usage() else state.usage
    val context = if (demo) usage.prompt else state.contextTokens
    val currentTurn = turns.values.lastOrNull()

    // 会话 / 审阅 / 工具 share one pager: a left swipe leaves the transcript for the change list,
    // one more swipe reaches files and commands (previously hidden behind two menu rows).
    val pageNow by rememberUpdatedState(pager.currentPage)
    // The pager swallows horizontal drags, so NavHost never sees a right swipe. Watching them in the
    // Initial pass (without consuming) gives page 0 the Wear "swipe back" gesture again.
    val backSwipe = Modifier.pointerInput(Unit) {
        val threshold = 90.dp.toPx()
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var dx = 0f
            var dy = 0f
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull() ?: break
                dx += change.positionChange().x
                dy += change.positionChange().y
                if (!change.pressed) break
            }
            if (pageNow == 0 && dx > threshold && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f) {
                nav.popBackStack()
            }
        }
    }
    Box(Modifier.fillMaxSize().then(backSwipe)) {
    androidx.compose.foundation.pager.HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
        when (page) {
            // 对话 / 上下文详情 / 工作区文件 / 命令: four swipes, no menu digging.
            1 -> ContextPage(
                usage = if (demo) Demo.usage() else state.usage,
                used = if (demo) Demo.usage().prompt else state.contextTokens,
                ceiling = if (demo) 61_500L else state.usageCeiling,
            )
            2 -> FilesScreen(app, nav, sessionId)
            3 -> CommandsScreen(app, nav, sessionId)
            else -> DshScreen(listState, autoCenter = false, bottomInset = 92.dp) {
        item {
            Text(
                text = when {
                    demo -> "整理 NCP 分片文档"
                    chat.isPending -> "新会话"
                    else -> state.title ?: "会话"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (state.error != null && !demo) item { ErrorBanner(state.error!!) }
        if (state.loading && !demo) item { Loading("正在同步") }

        val approval = if (demo) Demo.approval() else state.approval
        if (approval != null) {
            item {
                ApprovalCard(approval = approval, onAnswer = { allowed -> scope.launch { chat.answerApproval(allowed) } })
            }
        }
        val asked = if (demo) Demo.asked() else state.asked
        if (asked != null) {
            item {
                AskedCard(
                    asked = asked,
                    onSubmit = { selected, custom -> scope.launch { chat.answerQuestion(selected, custom) } },
                )
            }
        }
        if (rows.isEmpty() && !state.loading) {
            item {
                EmptyHint(
                    if (chat.isPending) {
                        "这是草稿。发出第一条消息后，电脑上才会真正创建这个会话。"
                    } else {
                        "还没有消息。点下面的「回复」开始。"
                    },
                )
            }
        }
        if (state.hasMore) {
            item {
                ActionRow(
                    icon = R.drawable.ic_m3_history,
                    label = "更早的消息",
                    onClick = { scope.launch { chat.loadOlder() } },
                )
            }
        }

        items(entries, key = { it.key }) { entry ->
            when (entry) {
                is ChatEntry.Message -> MessageRow(
                    row = entry.row,
                    showReasoning = settings.showReasoning,
                    showToolCalls = settings.showToolCalls,
                    showContextRows = settings.showContextRows,
                    markdown = settings.markdown,
                    showToolOutput = settings.showToolOutput,
                    onOpenFile = { path ->
                        NavArgs.filePath = path
                        nav.navigate(Routes.file(sessionId))
                    },
                )

                is ChatEntry.TurnHead -> TurnHeadRow(
                    turn = entry.turn,
                    running = running,
                    expanded = expandedTurns[entry.turn.index] == true,
                    onToggle = { expandedTurns[entry.turn.index] = expandedTurns[entry.turn.index] != true },
                )

                is ChatEntry.TurnTail -> TurnTailCard(
                    turn = entry.turn,
                    onOpenArtifact = { path ->
                        NavArgs.filePath = path
                        nav.navigate(Routes.file(sessionId))
                    },
                )
            }
        }

        // Nothing has been billed yet (fresh draft or brand-new session): an all-zero strip is noise.
        if (settings.showUsageBar && (usage.total > 0 || context > 0)) {
            item {
                ChatStatsCard(
                    usage = usage,
                    contextTokens = context,
                    turn = currentTurn,
                    running = running,
                )
            }
        }
        item {
            val currentLabel = when {
                demo -> "deepseek-v3"
                currentModel != null -> catalog.firstOrNull {
                    it.provider == currentModel!!.provider && it.model == currentModel!!.model &&
                        (it.reasoningEffort == null || it.reasoningEffort == currentModel!!.reasoningEffort)
                }?.label ?: currentModel!!.label ?: currentModel!!.model
                catalogDefault != null -> catalogDefault!!.label ?: catalogDefault!!.model
                settings.lastModel.isNotBlank() -> settings.lastModel
                else -> "默认模型"
            }
            ActionRow(
                icon = R.drawable.ic_m3_memory,
                label = "模型",
                secondary = currentLabel,
                trailing = "▾",
                onClick = { showModels = true },
            )
        }
        item {
            val presetLabel = when {
                demo -> "只读：改动前先问"
                // The Host reports preset values ("workspace-write"); the catalogue carries the
                // names it wants shown, so translate before printing the raw value.
                currentPermission != null -> permissionOptions.firstOrNull { it.first == currentPermission }?.second
                    ?: currentPermission!!
                permissionOptions.isNotEmpty() -> permissionOptions.first().second
                else -> "电脑未上报"
            }
            ActionRow(
                icon = R.drawable.ic_m3_shield,
                label = "访问权限",
                secondary = presetLabel,
                trailing = "▾",
                onClick = { showPermissions = true },
            )
        }
        item {
            if (running) {
                ActionRow(icon = R.drawable.ic_m3_stop, label = "停止", onClick = { scope.launch { chat.stop() } })
            }
            PrimaryAction(
                icon = R.drawable.ic_m3_send,
                label = "回复",
                onClick = { nav.navigate(Routes.input(sessionId)) },
            )
        }
            }
        }
    }

    // Page dots: the pager is the only navigation affordance, so it must show where you are.
    PageDots(
        current = pager.currentPage,
        count = 3,
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp),
    )
    }

    if (showModels) {
        ModelSheet(
            options = if (catalog.isEmpty()) Demo.catalog() else catalog,
            onDismiss = { showModels = false },
            current = currentModel
                ?: catalogDefault
                ?: catalog.firstOrNull { option ->
                    option.model == settings.lastModel &&
                        (settings.lastModelProvider.isBlank() || option.provider == settings.lastModelProvider)
                },
            onSelect = { option ->
                showModels = false
                app.settingsStore.update { it.copy(lastModelProvider = option.provider, lastModel = option.model, lastEffort = option.reasoningEffort) }
                scope.launch { app.client.selectModel(option, sessionId) }
            },
        )
    }

    if (showPermissions) {
        PermissionSheet(
            options = permissionOptions,
            current = currentPermission,
            onDismiss = { showPermissions = false },
            onSelect = { preset ->
                showPermissions = false
                scope.launch {
                    val effective = app.client.selectPermissionPreset(sessionId, preset)
                    if (effective == null) {
                        // The Host refused or said nothing: keep the projected value instead of faking it.
                    }
                }
            },
        )
    }
}

private fun permissionLabel(preset: com.kuinone.dsh.wear.data.PermissionPreset): String = when (preset) {
    com.kuinone.dsh.wear.data.PermissionPreset.ASK -> "只读：改动前先问"
    com.kuinone.dsh.wear.data.PermissionPreset.WORKSPACE -> "工作区内修改"
    com.kuinone.dsh.wear.data.PermissionPreset.FULL -> "完全权限"
}

/** Wire value the host expects (`ask` / `workspace` / `full`). */
private fun permissionWire(preset: com.kuinone.dsh.wear.data.PermissionPreset): String = when (preset) {
    com.kuinone.dsh.wear.data.PermissionPreset.ASK -> "ask"
    com.kuinone.dsh.wear.data.PermissionPreset.WORKSPACE -> "workspace"
    com.kuinone.dsh.wear.data.PermissionPreset.FULL -> "full"
}

/** One rendered transcript element: a message row, or the head/tail of a turn block. */
sealed interface ChatEntry {
    val key: String

    data class Message(val row: ChatReducer.Row) : ChatEntry {
        override val key: String get() = "row:" + row.id
    }

    data class TurnHead(val turn: ChatReducer.Turn) : ChatEntry {
        override val key: String get() = "head:" + turn.index
    }

    data class TurnTail(val turn: ChatReducer.Turn) : ChatEntry {
        override val key: String get() = "tail:" + turn.index
    }
}

/**
 * Groups the flat transcript into turn blocks.
 *
 * A finished turn hides its tool rows and reasoning unless the user expands it: that is what keeps
 * a 21-tool-call exchange readable on a 400 px screen while still leaving the final answer in place.
 */
private fun buildChatEntries(
    rows: List<ChatReducer.Row>,
    turns: Map<Int, ChatReducer.Turn>,
    running: Boolean,
    isExpanded: (Int) -> Boolean,
): List<ChatEntry> {
    val entries = ArrayList<ChatEntry>()
    // Older pages can be prepended while a turn spans them, so a turn may appear
    // in several non-adjacent runs and a row may arrive twice. Both would produce
    // duplicate lazy-list keys and crash the list, so track what was already emitted.
    val seenRows = HashSet<String>()
    val seenTurns = HashSet<Int>()
    val tailedTurns = HashSet<Int>()
    var index = 0
    while (index < rows.size) {
        val row = rows[index]
        val turn = turns[row.turn]
        if (!seenRows.add(row.id)) {
            index++
            continue
        }
        if (row.turn < 0 || turn == null) {
            entries += ChatEntry.Message(row)
            index++
            continue
        }
        if (seenTurns.add(row.turn)) entries += ChatEntry.TurnHead(turn)
        val collapsed = !isExpanded(row.turn) && turn.endedAt != null
        while (index < rows.size && rows[index].turn == row.turn) {
            val current = rows[index]
            val hide = collapsed && (current.role == ChatReducer.Role.TOOL || !current.reasoning.isNullOrBlank())
            if (!hide && seenRows.add(current.id)) entries += ChatEntry.Message(current)
            index++
        }
        if (tailedTurns.add(row.turn)) entries += ChatEntry.TurnTail(turn)
    }
    return entries
}

@Composable
private fun TurnHeadRow(turn: ChatReducer.Turn, running: Boolean, expanded: Boolean, onToggle: () -> Unit) {
    val live = remember(turn.index) { mutableStateOf(turn) }
    LaunchedEffect(turn.index, running) { live.value = turn }
    val status = when {
        turn.endedAt == null -> "深度思考中"
        turn.status == ChatReducer.TurnStatus.FAILED -> "未完成"
        turn.status == ChatReducer.TurnStatus.STOPPED -> "已停止"
        else -> "已完成"
    }
    val detail = buildString {
        append(status)
        if (turn.toolCalls > 0) {
            append(" · ")
            append(turn.toolCalls)
            append(" 工具")
        }
    }
    ActionRow(
        icon = when {
            turn.endedAt == null -> R.drawable.ic_m3_hourglass
            turn.status == ChatReducer.TurnStatus.FAILED -> R.drawable.ic_m3_warning
            else -> R.drawable.ic_m3_task_alt
        },
        label = detail,
        // The summary is one line: "展开/收起" as text used to wrap and collide with it.
        compact = true,
        trailingIcon = if (turn.endedAt == null) {
            null
        } else if (expanded) {
            R.drawable.ic_m3_expand_less
        } else {
            R.drawable.ic_m3_expand_more
        },
        onClick = onToggle,
    )
}

@Composable
private fun TurnTailCard(turn: ChatReducer.Turn, onOpenArtifact: (String) -> Unit) {
    val finished = turn.endedAt != null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val elapsed by produceState(initialValue = turn.elapsedMs, turn.index, turn.endedAt) {
            while (turn.endedAt == null) {
                value = (System.currentTimeMillis() - turn.startedAt).coerceAtLeast(0)
                delay(1000)
            }
            value = turn.elapsedMs
        }
        Text(
            text = "已深度思考 " + formatDeepThink(elapsed) + if (finished) "" else "…",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Text(
            text = buildString {
                if (turn.usage.total > 0) {
                    append(" · ↑")
                    append(formatTokens(turn.usage.prompt))
                    append(" ↓")
                    append(formatTokens(turn.usage.output))
                }
                val hit = turn.usage.cacheHit ?: 0.0
                if (hit > 0.0) {
                    append(" · 缓存 ")
                    append((hit * 100).toInt())
                    append("%")
                }
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        if (turn.artifacts.isNotEmpty()) {
            DshChip(
                text = "产物 " + turn.artifacts.size,
                icon = R.drawable.ic_m3_article,
                onClick = { turn.artifacts.firstOrNull()?.let(onOpenArtifact) },
            )
        }
    }
}

/**
 * One-line usage strip: context size, prompt, output, cache hit rate and live speed.
 *
 * Icons replace labels — on a 400 px round watch a labelled six-row panel wasted a third of the
 * conversation area.
 */
@Composable
private fun ChatStatsCard(
    usage: ChatReducer.Usage,
    contextTokens: Long,
    turn: ChatReducer.Turn?,
    running: Boolean,
) {
    val seconds = ((turn?.elapsedMs ?: 0L) / 1000.0).coerceAtLeast(0.0)
    val tps = if (running && seconds > 0.5 && (turn?.usage?.output ?: 0) > 0) {
        (turn!!.usage.output / seconds)
    } else {
        0.0
    }
    val hit = usage.cacheHit ?: 0.0
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StatChip(R.drawable.ic_m3_data_usage, formatTokens(if (contextTokens > 0) contextTokens else usage.prompt))
        StatChip(R.drawable.ic_m3_arrow_upward, formatTokens(usage.prompt))
        StatChip(R.drawable.ic_m3_arrow_downward, formatTokens(usage.output))
        StatChip(
            R.drawable.ic_m3_database,
            if (usage.prompt > 0) (hit * 100).toInt().toString() + "%" else "—",
        )
        if (tps > 0) StatChip(R.drawable.ic_m3_speed, String.format(java.util.Locale.US, "%.1f", tps))
    }
}

@Composable
private fun StatChip(icon: Int, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(11.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.size(2.dp))
        Text(
            text = value,
            softWrap = false,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ModelSheet(
    options: List<ModelOption>,
    current: ModelOption?,
    onDismiss: () -> Unit,
    onSelect: (ModelOption) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Panel(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(18.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "选择模型",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                )
                val unmatched = current != null && options.none { option ->
                    option.provider == current.provider && option.model == current.model &&
                        (option.reasoningEffort == null || option.reasoningEffort == current.reasoningEffort)
                }
                if (unmatched) {
                    Text(
                        text = "当前用的是 " + current!!.provider + "/" + current!!.model + "，不在电脑给的列表里",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (current == null) {
                    Text(
                        text = "电脑还没有上报这个会话在用什么模型",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                options.forEach { option ->
                    // The Host names models ("快速") and providers ("Redstix WB"); showing the raw
                    // ids instead is what made the list look broken. Efforts are part of the answer.
                    val active = current != null && option.provider == current.provider &&
                        option.model == current.model &&
                        (option.reasoningEffort == null || option.reasoningEffort == current.reasoningEffort)
                    ActionRow(
                        icon = if (active) R.drawable.ic_m3_check_circle else R.drawable.ic_m3_memory,
                        label = listOfNotNull(option.label ?: option.model, option.effortLabel).joinToString(" · "),
                        secondary = option.providerLabel ?: option.provider,
                        trailing = if (active) "使用中" else null,
                        onClick = { onSelect(option) },
                    )
                }
                PrimaryAction(icon = R.drawable.ic_m3_close, label = "关闭", onClick = onDismiss)
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val minutes = total / 60
    val seconds = total % 60
    return if (minutes > 0) "${minutes}分${seconds}秒" else "${seconds}秒"
}

/** "38 秒" / "2 分 13 秒": the deep-thinking readout on the turn tail. */
private fun formatDeepThink(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return if (total < 60) "$total 秒" else "${total / 60} 分 ${total % 60} 秒"
}

private fun formatClock(at: Long): String {
    val format = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
    return format.format(java.util.Date(at))
}

private fun formatTokens(value: Long): String = when {
    value >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000 -> String.format(java.util.Locale.US, "%.1fk", value / 1000.0)
    else -> value.toString()
}

/** Source-looking paths in an answer: `src/Main.kt`, `docs/x.md`, `build.gradle.kts`. */
private val FILE_REF = Regex("(?:^|[\\s`(\"'])([A-Za-z0-9_./-]+\\.(?:kt|kts|java|md|mdx|txt|json|gradle|toml|yml|yaml|xml|ts|tsx|js|jsx|py|rs|go|c|h|cpp|hpp|sh|ps1|html|css|sql))(?![A-Za-z0-9_])")

private fun fileRefs(text: String): List<String> =
    FILE_REF.findAll(text).mapNotNull { it.groups[1]?.value }.filter { it.contains('/') || it.contains('.') }
        .distinct().toList()

@Composable
private fun MessageRow(
    row: ChatReducer.Row,
    showReasoning: Boolean,
    showToolCalls: Boolean,
    showContextRows: Boolean,
    markdown: Boolean,
    showToolOutput: Boolean,
    onOpenFile: (String) -> Unit = {},
) {
    when (row.role) {
        ChatReducer.Role.USER -> Panel(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = RoundedCornerShape(14.dp),
        ) {
            Text(
                text = row.text,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        ChatReducer.Role.ASSISTANT -> Column(modifier = Modifier.fillMaxWidth()) {
            if (showReasoning && !row.reasoning.isNullOrBlank()) {
                Text(
                    text = row.reasoning!!,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            val body = row.text.ifBlank { if (row.streaming) "…" else "" }
            val bodyColor = if (row.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            if (markdown && !row.streaming) {
                MarkdownText(
                    markdown = body,
                    color = bodyColor,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            } else {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = bodyColor,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
            // Paths in the answer become shortcuts into the workspace viewer.
            if (!row.streaming) {
                fileRefs(body).take(3).forEach { path ->
                    DshChip(
                        text = path.substringAfterLast('/'),
                        icon = R.drawable.ic_m3_description,
                        onClick = { onOpenFile(path) },
                    )
                }
            }
        }
        ChatReducer.Role.TOOL -> if (showToolCalls) {
            var expanded by remember(row.id) { androidx.compose.runtime.mutableStateOf(false) }
            Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
                    .clickable(enabled = !row.detail.isNullOrBlank()) { expanded = !expanded },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_m3_terminal),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = (row.toolName ?: "工具") + if (row.text.isBlank()) "" else " · ${row.text}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (row.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 6.dp),
                )
                if (!row.detail.isNullOrBlank()) {
                    Text(
                        text = if (expanded) "收起" else "详情",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (expanded && showToolOutput && !row.detail.isNullOrBlank()) {
                Text(
                    text = row.detail!!,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 22.dp, top = 4.dp, end = 4.dp),
                )
            }
            }
        }
        ChatReducer.Role.SYSTEM -> if (showContextRows) {
            Text(
                text = row.text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun ApprovalCard(approval: ChatReducer.Approval, onAnswer: (Boolean) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_m3_shield),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "需要你确认",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(start = 6.dp),
                )
                Text(
                    text = approval.toolName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.End,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .weight(1f),
                )
            }
            val reason = approval.reason
            if (!reason.isNullOrBlank()) {
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactButton(
                    onClick = { onAnswer(true) },
                    modifier = Modifier.weight(1f),
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_m3_check),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                    label = { ButtonLabel("允许") },
                )
                CompactButton(
                    onClick = { onAnswer(false) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outline,
                    ),
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_m3_close),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                    label = { ButtonLabel("拒绝") },
                )
            }
        }
    }
}

@Composable
private fun AskedCard(
    asked: ChatReducer.Asked,
    onSubmit: (Map<String, List<String>>, String?) -> Unit,
) {
    val question = asked.questions.firstOrNull() ?: return
    val picked = remember(question.id) { mutableStateMapOf<String, Boolean>() }
    var custom by remember(question.id) { mutableStateOf("") }
    val multi = question.multiSelect

    Card(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_m3_help),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "需要你回答",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            Text(
                text = question.prompt,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (question.options.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                // Options stay on one scrollable line: a stacked list made the card taller than the
                // round bezel and the top of the question was clipped.
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    question.options.forEach { option ->
                        DshChip(
                            text = option,
                            selected = picked[option] == true,
                            onClick = {
                                if (multi) {
                                    picked[option] = picked[option] != true
                                } else {
                                    picked.clear()
                                    picked[option] = true
                                }
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            val submit: () -> Unit = {
                val choices = picked.filterValues { it }.keys.toList()
                val answer = if (choices.isEmpty() && question.options.isEmpty()) custom.trim() else null
                onSubmit(mapOf(question.id to choices), custom.trim().ifBlank { answer })
            }
            // A full-width primary button pushed this card past the bezel; a compact send button
            // beside the field keeps the whole request inside one screen.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Panel(
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    BasicTextField(
                        value = custom,
                        onValueChange = { custom = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        textStyle = tightStyle().copy(color = MaterialTheme.colorScheme.onSurface),
                        maxLines = 1,
                        decorationBox = { inner ->
                            if (custom.isEmpty()) {
                                Text(
                                    text = "补充你的回答…",
                                    style = tightStyle(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            inner()
                        },
                    )
                }
                Spacer(Modifier.width(6.dp))
                CompactButton(onClick = submit) {
                    Icon(
                        painter = painterResource(R.drawable.ic_m3_send),
                        contentDescription = "提交回答",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun InputScreen(app: DshWearApp, nav: NavHostController, sessionId: String) {
    val chat = remember(sessionId) { app.client.chat(sessionId) }
    val state by chat.state.collectAsStateWithLifecycle()
    val settings by app.settingsStore.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var text by remember(sessionId) { mutableStateOf(settings.drafts[sessionId].orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    // Autosave: leaving the composer must not lose what was typed.
    LaunchedEffect(text, sessionId) {
        delay(400)
        app.settingsStore.update { current ->
            current.copy(
                drafts = if (text.isBlank()) current.drafts - sessionId
                else current.drafts + (sessionId to text),
            )
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    val haptic = com.kuinone.dsh.wear.ui.rememberHaptics()

    fun submit() {
        val value = text.trim()
        if (value.isEmpty()) return
        keyboard?.hide()
        scope.launch {
            val failure = chat.send(value, settings.sendMode == SendMode.STEER && state.running)
            if (failure == null) {
                haptic(com.kuinone.dsh.wear.ui.Haptic.Send)
                text = ""
                nav.popBackStack()
            } else {
                error = failure
            }
        }
    }

    DshScreen {
        item { PageHeader(if (state.running) "继续对话" else "发送消息") }
        if (error != null) item { ErrorBanner(error!!) }
        item {
            Panel(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(16.dp),
            ) {
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    textStyle = tightStyle().copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    // Enter inserts a newline: sending is the send button's job only.
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    keyboardActions = KeyboardActions(onDone = null, onSend = null),
                    decorationBox = { inner ->
                        if (text.isEmpty()) {
                            Text(
                                text = "说点什么…",
                                style = tightStyle(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        inner()
                    },
                )
            }
        }
        item {
            PrimaryAction(
                icon = if (settings.sendMode == SendMode.STEER && state.running) R.drawable.ic_m3_animation else R.drawable.ic_m3_send,
                label = if (settings.sendMode == SendMode.STEER && state.running) "追加指令" else "发送",
                enabled = text.isNotBlank(),
                onClick = { submit() },
            )
        }
    }
}

/** Three dots under the pager: 会话 · 审阅 · 工具. */
@Composable
private fun PageDots(current: Int, count: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { index ->
            val active = index == current
            Box(
                Modifier
                    .size(if (active) 6.dp else 4.dp)
                    .background(
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        shape = CircleShape,
                    ),
            )
        }
    }
}

/**
 * 访问权限: the Host's own preset catalogue (`permissionPresets/catalog`).
 *
 * The desktop offers whatever the Host defines; inventing local names produced switches the Host
 * silently ignored. An empty catalogue means this Host cannot change permissions remotely, and the
 * sheet says so rather than offering dead buttons.
 */
@Composable
private fun PermissionSheet(
    options: List<Pair<String, String>>,
    current: String?,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Panel(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(18.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "执行权限",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                )
                if (options.isEmpty()) {
                    Text(
                        text = if (current == null) {
                            "这台电脑的会话没有上报可切换的权限档位。"
                        } else {
                            "当前档位：" + current + "。这台电脑不允许从手表切换权限。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                } else {
                    options.forEach { option ->
                        ActionRow(
                            icon = if (option.first == current) R.drawable.ic_m3_check_circle else R.drawable.ic_m3_shield,
                            label = option.second,
                            secondary = option.first,
                            trailing = if (option.first == current) "使用中" else null,
                            onClick = { onSelect(option.first) },
                        )
                    }
                }
                PrimaryAction(icon = R.drawable.ic_m3_close, label = "关闭", onClick = onDismiss)
            }
        }
    }
}
