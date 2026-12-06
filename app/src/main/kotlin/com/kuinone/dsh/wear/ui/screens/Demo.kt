package com.kuinone.dsh.wear.ui.screens

import com.kuinone.dsh.protocol.ChatReducer
import com.kuinone.dsh.wear.data.DshClient
import com.kuinone.dsh.wear.data.ModelOption
import com.kuinone.dsh.wear.data.SessionRow
import java.util.concurrent.TimeUnit

/**
 * Sample data for the "preview mode" switch. It exists so the interface can be inspected on a
 * watch that has no paired desktop yet — nothing here is ever sent anywhere.
 */
object Demo {

    fun sessions(): List<SessionRow> = listOf(
        SessionRow("demo-1", "整理 NCP 分片文档", now() - minutes(3), running = true, cwd = "~/work/nodestone", preset = "default"),
        SessionRow("demo-2", "修复手表断线重连", now() - minutes(48), running = false, cwd = "~/work/dsh-wear"),
        SessionRow("demo-3", "看下昨晚的构建日志", now() - hours(6), running = false, cwd = "~/work/nodestone"),
        SessionRow("demo-4", "未命名会话", now() - hours(9), running = false, cwd = null, blank = true, untitled = true),
    )

    fun catalog(): List<ModelOption> = listOf(
        ModelOption("deepseek", "deepseek-v4", "high"),
        ModelOption("deepseek", "deepseek-v4-lite", null),
        ModelOption("anthropic", "claude-sonnet-4.6", "medium"),
    )


    /** A small file tree for the workspace browser while no Host is connected. */
    fun files(path: String): List<DshClient.FileEntry> {
        val base = if (path == "." || path.isBlank()) "" else path.trimEnd('/')
        fun entry(name: String, directory: Boolean, bytes: Long? = null) = DshClient.FileEntry(
            name = name,
            path = if (base.isEmpty()) name else base + "/" + name,
            directory = directory,
            bytes = bytes,
        )
        return when {
            base.isEmpty() -> listOf(
                entry("docs", true),
                entry("protocol", true),
                entry("README.md", false, 8_400L),
                entry("build.gradle.kts", false, 2_100L),
            )
            base == "docs" -> listOf(
                entry("wire-spec.md", false, 22_800L),
                entry("screenshots", true),
            )
            base == "protocol" -> listOf(
                entry("NoiseIk.kt", false, 9_400L),
                entry("ChatReducer.kt", false, 15_300L),
            )
            else -> emptyList()
        }
    }

    fun rows(): List<ChatReducer.Row> = listOf(
        ChatReducer.Row(
            id = "demo-r1",
            turn = 0,
            role = ChatReducer.Role.USER,
            text = "把分片长度那节改一下，说明 4 MiB 上限的由来。",
            seq = 1,
        ),
        ChatReducer.Row(
            id = "demo-r2",
            turn = 0,
            role = ChatReducer.Role.ASSISTANT,
            text = "",
            reasoning = "先确认现有限制写在协议规范里，再改文档，避免两边口径不一致。",
            seq = 2,
        ),
        ChatReducer.Row(
            id = "demo-r3",
            turn = 0,
            role = ChatReducer.Role.TOOL,
            text = "grep -rn \"4 MiB\" docs/",
            toolName = "shell",
            seq = 3,
        ),
        ChatReducer.Row(
            id = "demo-r4",
            turn = 0,
            role = ChatReducer.Role.ASSISTANT,
            text = """
                | 改好了：分片上限现在写成 4 MiB。

                | 项目 | 上限 | 切片 |
                | --- | ---: | :--: |
                | 单条明文 | 4 MiB | 48 KiB |
                | 头开销 | 17 B | 1 字节对齐 |
                | 并发片数 | 8 | — |

                具体见 `docs/wire-spec.md`，校验和那段顺手也统一了。
            """.trimIndent().trim().trimStart('|').trim(),
            seq = 4,
        ),
        ChatReducer.Row(
            id = "demo-r5",
            turn = 1,
            role = ChatReducer.Role.USER,
            text = "顺手把校验和那段也统一一下。",
            seq = 5,
        ),
        ChatReducer.Row(
            id = "demo-r6",
            turn = 1,
            role = ChatReducer.Role.ASSISTANT,
            text = "正在核对校验和表述…",
            streaming = true,
            seq = 6,
        ),
    )

    fun approval(): ChatReducer.Approval = ChatReducer.Approval(
        eventId = "demo-e1",
        agentId = "demo-1",
        toolName = "shell",
        callId = "call-1",
        reason = "rm -rf build/ 会删除未跟踪的构建产物",
    )

    fun asked(): ChatReducer.Asked = ChatReducer.Asked(
        eventId = "demo-e2",
        agentId = "demo-1",
        questions = listOf(
            ChatReducer.Question(
                id = "q1",
                prompt = "要按哪个版本发布？",
                options = listOf("1.4.0 补丁", "1.5.0 功能", "先不发布"),
                multiSelect = false,
            ),
        ),
        deadline = now() + minutes(2),
    )

    fun status(): DshClient.Status = DshClient.Status(
        phase = DshClient.Phase.ONLINE,
        message = null,
        hostName = "预览模式",
        serverUrl = "https://dsh.r2049.cn",
        connectedAt = now(),
    )

    private fun now() = System.currentTimeMillis()
    private fun minutes(value: Long) = TimeUnit.MINUTES.toMillis(value)
    private fun hours(value: Long) = TimeUnit.HOURS.toMillis(value)

    /** Two turns: one finished with tool calls, one still running — the two states the UI must show. */
    fun turns(): Map<Int, com.kuinone.dsh.protocol.ChatReducer.Turn> {
        val now = System.currentTimeMillis()
        return mapOf(
            0 to com.kuinone.dsh.protocol.ChatReducer.Turn(
                index = 0,
                startedAt = now - 92_000,
                endedAt = now - 40_000,
                status = com.kuinone.dsh.protocol.ChatReducer.TurnStatus.COMPLETED,
                toolCalls = 3,
                artifacts = setOf("docs/wire-spec.md", "docs/api-rest.md"),
                usage = com.kuinone.dsh.protocol.ChatReducer.Usage(
                    input = 12_400, output = 1_180, cacheRead = 48_000, cacheWrite = 1_200,
                ),
            ),
            1 to com.kuinone.dsh.protocol.ChatReducer.Turn(
                index = 1,
                startedAt = now - 18_000,
                usage = com.kuinone.dsh.protocol.ChatReducer.Usage(input = 1_020, output = 260),
            ),
        )
    }

    fun usage(): com.kuinone.dsh.protocol.ChatReducer.Usage =
        com.kuinone.dsh.protocol.ChatReducer.Usage(input = 12_400, output = 2_140, cacheRead = 48_200, cacheWrite = 900)

    fun gitStatus(): DshClient.GitStatus = DshClient.GitStatus(
        isRepo = true,
        branch = "main",
        files = listOf(
            DshClient.GitFile("app/src/main/kotlin/com/kuinone/dsh/wear/ui/screens/ScreensHome.kt", null, "modified", 24, 6, false),
            DshClient.GitFile("protocol/src/main/kotlin/com/kuinone/dsh/protocol/ChatReducer.kt", null, "modified", 61, 12, false),
            DshClient.GitFile("docs/wire-spec.md", null, "added", 120, 0, false),
            DshClient.GitFile("res/drawable/icon.png", null, "deleted", 0, 0, true),
        ),
        totalFiles = 4,
        truncated = false,
    )

/** Rendered sample for the demo file screen: headings, a list, inline code and a fenced block. */
fun fileText(path: String = "README.md"): com.kuinone.dsh.wear.data.DshClient.FileText = com.kuinone.dsh.wear.data.DshClient.FileText(
    path = path.ifBlank { "README.md" },
    text = """# DSH Remote Wear

手表端的 DSH 远程客户端。

## 能做什么

- 看会话、发消息、批准工具调用
- 审阅改动、读工作区文件

## 跑测试

```bash
gradle :protocol:test
```

行内代码 `NoteStone` 与 **粗体**、*斜体*。""",
    offset = 1,
    lines = 16,
    eof = true,
)
}
