package com.kuinone.dsh.wear.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.navigation.NavHostController
import com.kuinone.dsh.wear.DshWearApp
import com.kuinone.dsh.wear.data.DshClient
import com.kuinone.dsh.wear.ui.ActionRow
import com.kuinone.dsh.wear.ui.DshChip
import com.kuinone.dsh.wear.ui.DshScreen
import com.kuinone.dsh.wear.ui.M3Icons
import com.kuinone.dsh.wear.ui.PageHeader
import com.kuinone.dsh.wear.ui.Panel
import com.kuinone.dsh.wear.ui.tightStyle
import com.kuinone.dsh.wear.ui.PrimaryAction
import kotlinx.coroutines.launch

/**
 * Slash commands for one session. This is the watch-sized stand-in for a terminal: the Host runs
 * `commands/execute` and we show whatever text comes back.
 */
@Composable
fun CommandsScreen(app: DshWearApp, nav: NavHostController, sessionId: String) {
    val settings by app.settingsStore.settings.collectAsStateWithLifecycle()
    val listState: ScalingLazyListState = androidx.wear.compose.foundation.lazy.rememberScalingLazyListState()
    val scope = rememberCoroutineScope()
    // A tester can hand the field a starting line (`am start --es dsh_cmd "/acp"`), so the 执行
    // button is reachable without typing on a watch keyboard.
    var line by remember { mutableStateOf(app.consumePendingCommand()?.takeIf { it.isNotBlank() } ?: "/") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<DshClient.CommandResult?>(null) }

    // The Host is the only authority on which commands exist; the old hard-coded list named
    // commands this Host does not have, so tapping one ran nothing.
    var commands by remember { mutableStateOf<List<DshClient.HostCommand>>(emptyList()) }
    var loadError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sessionId) {
        app.client.listCommands(sessionId)
            .onSuccess { commands = it }
            .onFailure { loadError = app.friendlyError(it) }
    }

    fun run(text: String) {
        val command = text.trim()
        if (command.isEmpty() || busy) return
        busy = true
        result = null
        scope.launch {
            result = app.client.runCommand(sessionId, command)
            busy = false
        }
    }

    DshScreen(state = listState) {
        item { PageHeader("命令") }
        item {
            Panel(modifier = Modifier.fillMaxWidth()) {
                BasicTextField(
                    value = line,
                    onValueChange = { line = it },
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = tightStyle(
                        TextStyle(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                    ).copy(color = MaterialTheme.colorScheme.onSurface),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Send,
                    ),
                )
            }
        }
        item {
            PrimaryAction(
                icon = M3Icons.Terminal,
                label = if (busy) "执行中…" else "执行",
                enabled = !busy && line.isNotBlank(),
            ) { run(line) }
        }
        if (loadError != null) item { com.kuinone.dsh.wear.ui.ErrorBanner(loadError!!) }
        if (commands.isEmpty() && loadError == null) {
            item { com.kuinone.dsh.wear.ui.EmptyHint("正在读取电脑端的命令列表…") }
        }
        items(commands, key = { it.name }) { command ->
            ActionRow(
                icon = M3Icons.Terminal,
                label = "/" + command.name,
                secondary = command.description,
                enabled = !busy,
                onClick = {
                    val hinted = command.hint != null && !command.hint.startsWith("[")
                    line = if (hinted) "/" + command.name + " " else "/" + command.name
                    if (!hinted && command.hint == null) run("/" + command.name)
                },
            )
        }
        val current = result
        if (current != null) {
            item {
                when (current) {
                    is DshClient.CommandResult.Success ->
                        ActionRow(
                            icon = M3Icons.Check,
                            label = current.text.ifBlank { "执行完成" },
                            onClick = {},
                        )
                    is DshClient.CommandResult.Failure ->
                        ActionRow(
                            icon = M3Icons.Info,
                            label = current.message,
                            onClick = {},
                        )
                }
            }
        }
        if (settings.showIcons) {
            item { Text("提示：命令由电脑端执行，输出会回到会话记录里。命令要带 / 前缀。", style = MaterialTheme.typography.labelSmall) }
        }
    }
}
