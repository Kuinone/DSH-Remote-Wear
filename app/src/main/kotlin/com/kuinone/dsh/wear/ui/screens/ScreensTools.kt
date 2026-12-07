package com.kuinone.dsh.wear.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.kuinone.dsh.wear.DshWearApp
import com.kuinone.dsh.wear.R
import com.kuinone.dsh.wear.ui.ActionRow
import com.kuinone.dsh.wear.ui.DshScreen
import com.kuinone.dsh.wear.ui.EmptyHint
import com.kuinone.dsh.wear.ui.ErrorBanner
import com.kuinone.dsh.wear.ui.Loading
import com.kuinone.dsh.wear.ui.PageHeader
import com.kuinone.dsh.wear.ui.Panel
import com.kuinone.dsh.wear.ui.PrimaryAction
import com.kuinone.dsh.wear.ui.Routes
import com.kuinone.dsh.wear.ui.tightStyle
import kotlinx.coroutines.launch

/**
 * One place for the session-level extras: rename, fork, workspace files and the wire log.
 *
 * They live behind a single row on the chat screen so the transcript itself stays a transcript.
 */
@Composable
fun SessionToolsScreen(app: DshWearApp, nav: NavHostController, sessionId: String) {
    val scope = rememberCoroutineScope()
    val chat by remember(sessionId) { app.client.chat(sessionId) }.state.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    DshScreen {
        item { PageHeader("会话工具") }
        if (error != null) item { ErrorBanner(error!!) }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_folder,
                label = "工作区文件",
                secondary = "只读浏览电脑上的工程目录",
                onClick = { nav.navigate(Routes.files(sessionId)) },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_fork_right,
                label = if (busy == "fork") "正在分支…" else "分支会话",
                secondary = "从当前对话复制一份继续",
                enabled = busy == null,
                onClick = {
                    busy = "fork"
                    scope.launch {
                        val id = app.client.forkSession(sessionId)
                        busy = null
                        if (id != null) nav.navigate(Routes.chat(id))
                        else error = "电脑拒绝了分支请求"
                    }
                },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_edit,
                label = "重命名会话",
                onClick = { nav.navigate(Routes.rename(sessionId)) },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_monitoring,
                label = "连接日志",
                secondary = "最近的收发与断开原因",
                onClick = { nav.navigate(Routes.LOG) },
            )
        }
        item {
            Text(
                text = if (chat.running) "当前回合仍在运行" else "当前回合已结束",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
fun RenameScreen(app: DshWearApp, nav: NavHostController, sessionId: String) {
    val scope = rememberCoroutineScope()
    val chat by remember(sessionId) { app.client.chat(sessionId) }.state.collectAsStateWithLifecycle()
    var title by remember(sessionId) {
        mutableStateOf(
            com.kuinone.dsh.wear.ui.NavArgs.sessionTitle.ifBlank { chat.title.orEmpty() },
        )
    }
    var error by remember { mutableStateOf<String?>(null) }

    DshScreen {
        item { PageHeader("重命名") }
        if (error != null) item { ErrorBanner(error!!) }
        item {
            Panel(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                BasicTextField(
                    value = title,
                    onValueChange = { title = it.take(80) },
                    singleLine = true,
                    textStyle = tightStyle(MaterialTheme.typography.bodySmall).copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Start,
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }
        item {
            PrimaryAction(icon = R.drawable.ic_m3_check, label = "保存") {
                if (title.isBlank()) {
                    error = "标题不能为空"
                } else {
                    scope.launch {
                        val ok = runCatching { app.client.renameSession(sessionId, title.trim()) }.isSuccess
                        if (ok) {
                            app.client.refreshSessions()
                            nav.popBackStack()
                        } else {
                            error = "电脑拒绝了重命名"
                        }
                    }
                }
            }
        }
    }
}

/**
 * Read-only workspace browser.
 *
 * The directory stack lives in this screen instead of the URL, because workspace paths contain
 * slashes and escaping them through navigation routes is a gratuitous source of bugs.
 */
@Composable
fun FilesScreen(app: DshWearApp, nav: NavHostController, sessionId: String) {
    val scope = rememberCoroutineScope()
    var stack by remember(sessionId) { mutableStateOf(listOf(".")) }
    var entries by remember(sessionId) { mutableStateOf<List<com.kuinone.dsh.wear.data.DshClient.FileEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val path = stack.last()
    val demo = app.demoActive(app.settingsStore.settings.value)

    LaunchedEffect(sessionId, path, demo) {
        loading = true
        error = null
        if (demo) {
            // Preview mode has no Host, so show a plausible tree instead of an error banner.
            entries = com.kuinone.dsh.wear.ui.screens.Demo.files(path)
            loading = false
            return@LaunchedEffect
        }
        runCatching { app.client.listFiles(sessionId, path) }
            .onSuccess { result ->
                result.onSuccess { entries = it }
                    .onFailure { error = it.message ?: "无法读取目录" }
            }
            .onFailure { error = it.message ?: "无法读取目录" }
        loading = false
    }

    DshScreen {
        item { PageHeader("文件 · ${if (path == ".") "根目录" else path.substringAfterLast('/')}") }
        if (error != null) item { ErrorBanner(error!!) }
        if (loading) item { Loading("正在读取目录") }
        if (stack.size > 1) {
            item {
                ActionRow(icon = R.drawable.ic_m3_arrow_back, label = "上一级") { stack = stack.dropLast(1) }
            }
        }
        val list = entries.orEmpty()
        if (!loading && list.isEmpty() && error == null) item { EmptyHint("这个目录是空的") }
        items(list.sortedWith(compareBy({ !it.directory }, { it.name }))) { entry ->
            ActionRow(
                icon = if (entry.directory) R.drawable.ic_m3_folder else fileIcon(entry.name),
                label = entry.name,
                secondary = if (entry.directory) "目录" else entry.bytes?.let { formatBytes(it) },
                onClick = {
                    if (entry.directory) {
                        stack = stack + entry.path
                    } else {
                        com.kuinone.dsh.wear.ui.NavArgs.filePath = entry.path
                        nav.navigate(Routes.file(sessionId))
                    }
                },
            )
        }
    }
}

@Composable
fun FileScreen(app: DshWearApp, nav: NavHostController, sessionId: String, path: String) {
    val scope = rememberCoroutineScope()
    var text by remember(path) { mutableStateOf<com.kuinone.dsh.wear.data.DshClient.FileText?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(sessionId, path) {
        if (app.demoActive(app.settingsStore.settings.value)) {
            text = Demo.fileText(path)
            return@LaunchedEffect
        }
        if (path.isBlank()) {
            error = "没有选中文件"
            return@LaunchedEffect
        }
        runCatching { app.client.readFile(sessionId, path) }
            .onSuccess { result ->
                result.onSuccess { text = it }.onFailure { error = it.message ?: "无法读取文件" }
            }
            .onFailure { error = it.message ?: "无法读取文件" }
    }

    // The loaded document knows its own name; the route argument may be empty (demo entry point).
    val body = text
    val shownPath = body?.path?.takeIf { it.isNotBlank() } ?: path
    val extension = shownPath.substringAfterLast('/', "").substringAfterLast('.', "").lowercase()
    // A file without an extension can still be Markdown; sniff the first heading so `notes` renders.
    val sniffed = body?.text?.let { it.startsWith("# ") || it.contains("\n## ") || it.contains("\n```") } == true
    val isMarkdown = extension in MARKDOWN_EXTENSIONS || (extension.isBlank() && sniffed)
    val isImage = extension in IMAGE_EXTENSIONS
    // Markdown opens rendered; the toggle keeps the raw source one tap away.
    var rendered by remember(shownPath) { mutableStateOf(true) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var image by remember(shownPath) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var imageError by remember(shownPath) { mutableStateOf<String?>(null) }
    var saved by remember(shownPath) { mutableStateOf<String?>(null) }
    LaunchedEffect(shownPath) {
        if (!isImage) return@LaunchedEffect
        app.client.readBytes(sessionId, shownPath)
            .onSuccess { bytes ->
                image = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (image == null) imageError = "服务端返回的字节不是可识别的图片"
            }
            .onFailure { imageError = it.message ?: "读取图片失败" }
    }
    DshScreen {
        item { PageHeader(path.substringAfterLast('/')) }
        if (error != null) item { ErrorBanner(error!!) }
        if (body == null && error == null) item { Loading("正在读取文件") }
        if (body != null) {
            if (isMarkdown) {
                item {
                    ActionRow(
                        icon = if (rendered) R.drawable.ic_m3_description else R.drawable.ic_m3_code,
                        label = if (rendered) "显示源码" else "渲染 Markdown",
                        secondary = "当前：" + if (rendered) "渲染" else "源码",
                        onClick = { rendered = !rendered },
                    )
                }
            }
            if (isImage) {
                when {
                    image != null -> item {
                        androidx.compose.foundation.Image(
                            bitmap = image!!.asImageBitmap(),
                            contentDescription = path.substringAfterLast('/'),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(170.dp)
                                .clip(RoundedCornerShape(14.dp)),
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        )
                    }
                    imageError != null -> item { ErrorBanner(imageError!!) }
                    else -> item { Loading("正在读取图片") }
                }
            } else {
                item {
                    when {
                        isMarkdown && rendered -> com.kuinone.dsh.wear.ui.MarkdownText(
                            markdown = body.text.ifBlank { "（空文件）" },
                            base = MaterialTheme.typography.bodySmall,
                        )
                        else -> com.kuinone.dsh.wear.ui.CodeView(
                            code = body.text.ifBlank { "（空文件）" },
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }
                }
            }
            item {
                ActionRow(
                    icon = R.drawable.ic_m3_article,
                    label = "保存到手表",
                    secondary = saved ?: "存到应用专属目录，可用文件管理器取走",
                ) {
                    val dir = context.getExternalFilesDir(null) ?: context.filesDir
                    val target = java.io.File(dir, shownPath.substringAfterLast('/').ifBlank { "file.txt" })
                    runCatching {
                        target.parentFile?.mkdirs()
                        target.writeText(body.text)
                    }.onSuccess { saved = "已保存：" + target.absolutePath }
                        .onFailure { saved = "保存失败：" + (it.message ?: "") }
                }
            }
            if (!body.eof) {
                item {
                    ActionRow(icon = R.drawable.ic_m3_chevron_right, label = "继续读取") {
                        scope.launch {
                            app.client.readFile(sessionId, path, body.offset + body.lines)
                                .onSuccess { next ->
                                    // Pages must accumulate, otherwise "继续读取" replaces the head.
                                    text = next.copy(
                                        text = body.text + "\n" + next.text,
                                        offset = body.offset,
                                        lines = body.lines + next.lines,
                                    )
                                }
                                .onFailure { error = it.message }
                        }
                    }
                }
            }
        }
    }
}

/** The wire log: what was sent, what broke, and when. */
@Composable
fun LogScreen(app: DshWearApp, nav: NavHostController) {
    val lines by app.client.log.collectAsStateWithLifecycle()
    DshScreen {
        item { PageHeader("连接日志") }
        if (lines.isEmpty()) item { EmptyHint("还没有记录") }
        items(lines.reversed(), key = { it }) { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
        item { Text(app.client.diagnostics(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
    bytes >= 1024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

/**
 * Extensions the viewer treats as Markdown, images, or code.
 *
 * The Host returns plain text for any file it can read (`workspaceFiles/read`), so the watch only
 * chooses how to present it: rendered markdown, monospace source, or a "no image preview" note.
 */
private val MARKDOWN_EXTENSIONS = setOf("md", "markdown", "mdx")

/** One icon per family, so a directory listing is scannable on a 400 px screen. */
private fun fileIcon(name: String): Int {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        in MARKDOWN_EXTENSIONS -> R.drawable.ic_m3_description
        in IMAGE_EXTENSIONS -> R.drawable.ic_m3_image
        "json", "yaml", "yml", "toml", "xml", "ini", "conf", "csv" -> R.drawable.ic_m3_code_blocks
        "kt", "kts", "java", "ts", "tsx", "js", "py", "rs", "go", "c", "h", "cpp", "cs", "rb", "php", "sh", "ps1", "gradle" -> R.drawable.ic_m3_code
        else -> R.drawable.ic_m3_description
    }
}
private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif")
