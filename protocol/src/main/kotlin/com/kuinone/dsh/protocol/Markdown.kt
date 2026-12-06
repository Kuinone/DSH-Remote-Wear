package com.kuinone.dsh.protocol

/**
 * 一个带样式的文本片段。
 *
 * 手表端一次只显示几行，样式信息越扁平越好渲染：把粗体/斜体这些布尔量摊平成字段，
 * 界面层再翻译成 Compose 的 SpanStyle，避免解析层依赖任何 UI 类型。
 */
data class MdRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val strike: Boolean = false,
    val link: String? = null,
)

/** 块级元素。渲染顺序即列表顺序，块与块之间由界面层加间距。 */
enum class MdAlign { LEFT, CENTER, RIGHT }

sealed interface MdBlock {
    data class Paragraph(val runs: List<MdRun>) : MdBlock

    data class Heading(val level: Int, val runs: List<MdRun>) : MdBlock

    /** [start] 只对有序列表有意义：AI 回答里的编号常常从 3 开始续写。 */
    data class Bullets(
        val items: List<List<MdRun>>,
        val ordered: Boolean,
        val start: Int = 1,
    ) : MdBlock

    data class Code(val language: String?, val text: String) : MdBlock

    data class Quote(val runs: List<MdRun>) : MdBlock

    /** GFM pipe table. 单元格内的行内样式仍走 [MdRun] 解析，列对齐来自分隔行。 */
    data class Table(
        val header: List<List<MdRun>>,
        val aligns: List<MdAlign>,
        val rows: List<List<List<MdRun>>>,
    ) : MdBlock

    data object Rule : MdBlock
}

/**
 * 把 AI 回答里的 Markdown 解析成块列表。
 *
 * 只实现回答里真正会出现的子集（围栏代码、`#` 标题、无序/有序列表、引用、分隔线、段落），
 * 理由有两个：手表端不允许引入第三方 markdown 库；而且流式输出时常有「半个标记」，
 * 所以任何配对失败的标记都必须原样留在文本里，宁可少一种样式也不能丢字。
 *
 * 对任意输入都不抛异常——解析中途若出现意外，退回整段纯文本，保证调用方不用包 try。
 */
fun parseMarkdown(source: String): List<MdBlock> {
    if (source.isEmpty()) return emptyList()
    return try {
        parseBlocks(source)
    } catch (t: Throwable) {
        // 兜底：真踩到未预料的输入，丢掉样式但不丢内容。
        listOf(MdBlock.Paragraph(listOf(MdRun(source))))
    }
}

// ---------------------------------------------------------------- 块级解析

private val HEADING = Regex("""^ {0,3}(#{1,6})[ \t]*(.*)$""")
private val RULE = Regex("""^ {0,3}(?:(?:\*[ \t]*){3,}|(?:-[ \t]*){3,}|(?:_[ \t]*){3,})$""")
private val QUOTE = Regex("""^ {0,3}>[ \t]?(.*)$""")
private val BULLET = Regex("""^([ \t]*)([-*+])[ \t]+(.*)$""")
private val ORDERED = Regex("""^([ \t]*)(\d{1,9})[.)][ \t]+(.*)$""")

private val FENCE = "```"

private fun parseBlocks(source: String): List<MdBlock> {
    val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val blocks = ArrayList<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i].trimEnd()
        if (line.isBlank()) {
            i++
            continue
        }

        if (isFence(line)) {
            i = readFence(lines, i, blocks)
            continue
        }

        val heading = HEADING.matchEntire(line)
        if (heading != null) {
            // 只去掉「空格 + #」的收尾序列，`## C#` 这类标题里的 # 要留住。
            val text = heading.groupValues[2].trim().replace(Regex("[ \t]+#+$"), "").trim()
            if (text.isNotEmpty()) {
                val level = heading.groupValues[1].length.coerceIn(1, 6)
                blocks += MdBlock.Heading(level, inline(text))
                i++
                continue
            }
        }

        if (RULE.matches(line)) {
            blocks += MdBlock.Rule
            i++
            continue
        }

        if (QUOTE.matches(line)) {
            // 多行引用合并成一段：400px 圆屏上按行拆开只会把内容切得更碎。
            val parts = ArrayList<String>()
            while (i < lines.size) {
                val quote = QUOTE.matchEntire(lines[i].trimEnd()) ?: break
                val body = quote.groupValues[1].trim()
                if (body.isNotEmpty()) parts += body
                i++
            }
            blocks += MdBlock.Quote(inline(parts.joinToString(" ")))
            continue
        }

        if (isTableStart(lines, i)) {
            i = readTable(lines, i, blocks)
            continue
        }

        if (BULLET.matches(line) || ORDERED.matches(line)) {
            i = readList(lines, i, blocks)
            continue
        }

        // 段落：连续非空行按软换行拼成一句。
        val parts = ArrayList<String>()
        while (i < lines.size) {
            val body = lines[i].trim()
            if (body.isEmpty()) break
            if (parts.isNotEmpty() && startsBlock(body)) break
            if (parts.isNotEmpty() && isTableStart(lines, i)) break
            parts += body
            i++
        }
        val runs = inline(parts.joinToString(" "))
        if (runs.isNotEmpty()) blocks += MdBlock.Paragraph(runs)
    }
    return blocks
}

private fun isFence(line: String): Boolean = line.trimStart().startsWith(FENCE)

/** 围栏代码：块内一律原样保留；没有闭合围栏时把剩余全文当代码，流式输出会用到。 */
private fun readFence(lines: List<String>, at: Int, blocks: MutableList<MdBlock>): Int {
    val info = lines[at].trimStart().removePrefix(FENCE).trim()
    val language = info.takeWhile { !it.isWhitespace() }.ifEmpty { null }
    val body = StringBuilder()
    var i = at + 1
    while (i < lines.size && !isFence(lines[i])) {
        if (i > at + 1) body.append('\n')
        body.append(lines[i].trimEnd())
        i++
    }
    if (i < lines.size) i++ // 跳过闭合围栏
    blocks += MdBlock.Code(language, body.toString())
    return i
}

/** 列表：同一串标记行算一个块；缩进的续行并进当前项，方便写多行的说明。 */
private fun readList(lines: List<String>, at: Int, blocks: MutableList<MdBlock>): Int {
    val items = ArrayList<ArrayList<String>>()
    var ordered = false
    var start = 1
    var i = at
    var blankSeen = false
    while (i < lines.size) {
        val line = lines[i].trimEnd()
        if (line.isBlank()) {
            if (blankSeen) break // 连续空行才真的结束列表，允许项之间空一行
            blankSeen = true
            i++
            continue
        }
        val bullet = BULLET.matchEntire(line)
        val numbered = ORDERED.matchEntire(line)
        if (bullet != null || numbered != null) {
            val isOrdered = numbered != null
            if (items.isNotEmpty() && isOrdered != ordered) break
            if (items.isEmpty()) {
                ordered = isOrdered
                if (numbered != null) start = numbered.groupValues[2].toIntOrNull() ?: 1
            }
            val text = if (numbered != null) numbered.groupValues[3] else bullet!!.groupValues[3]
            items += arrayListOf(text.trim())
            blankSeen = false
            i++
            continue
        }
        // 非标记行：只有缩进过的才当上一项的续行，否则列表到此为止（后面是新段落）。
        val indent = line.length - line.trimStart().length
        if (items.isNotEmpty() && indent > 0) {
            items.last().add(line.trim())
            blankSeen = false
            i++
            continue
        }
        break
    }
    blocks += MdBlock.Bullets(
        items = items.map { item -> inline(item.joinToString(" ")) },
        ordered = ordered,
        start = start,
    )
    return i
}

// ---------------------------------------------------------------- GFM 表格

/** 分隔行：`| --- | :--: | ---: |`，允许没有首尾竖线。 */
private val TABLE_DIVIDER = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")

/** 表格起始：当前行含未转义竖线，且下一行是分隔行。 */
private fun isTableStart(lines: List<String>, at: Int): Boolean {
    if (at + 1 >= lines.size) return false
    val head = lines[at]
    if (!head.contains('|')) return false
    val divider = lines[at + 1]
    if (!divider.contains('-')) return false
    if (!TABLE_DIVIDER.matches(divider)) return false
    return splitRow(head).size == splitRow(divider).size
}

/** 拆分单元格；`\\|` 保留成竖线字符交给行内解析（行内解析会把反斜杠转义处理掉）。 */
private fun splitRow(line: String): List<String> {
    val cells = ArrayList<String>()
    val current = StringBuilder()
    var escaped = false
    for (ch in line.trim()) {
        if (escaped) {
            // 单元格里的字面竖线：直接留下 `|`，行内解析不会再把它当分隔符。
            if (ch == '|') current.append('|') else { current.append('\\'); current.append(ch) }
            escaped = false
            continue
        }
        when (ch) {
            '\\' -> escaped = true
            '|' -> { cells += current.toString().trim(); current.setLength(0) }
            else -> current.append(ch)
        }
    }
    if (escaped) current.append('\\')
    cells += current.toString().trim()
    if (cells.isNotEmpty() && cells.first().isEmpty()) cells.removeAt(0)
    if (cells.isNotEmpty() && cells.last().isEmpty()) cells.removeAt(cells.lastIndex)
    return cells
}

private fun alignOf(cell: String): MdAlign {
    val text = cell.trim()
    val left = text.startsWith(":")
    val right = text.endsWith(":")
    return when {
        left && right -> MdAlign.CENTER
        right -> MdAlign.RIGHT
        else -> MdAlign.LEFT
    }
}

private fun readTable(lines: List<String>, at: Int, blocks: MutableList<MdBlock>): Int {
    val header = splitRow(lines[at]).map { inline(it) }
    val aligns = splitRow(lines[at + 1]).map { alignOf(it) }
    val width = header.size
    var i = at + 2
    val rows = ArrayList<List<List<MdRun>>>()
    while (i < lines.size) {
        val line = lines[i].trimEnd()
        if (line.isBlank() || !line.contains('|')) break
        val cells = splitRow(line)
        // 补齐/截断到表头宽度：AI 偶尔少写一格，不能让整张表错位。
        val padded = ArrayList<String>(width)
        for (column in 0 until width) padded += cells.getOrNull(column).orEmpty()
        rows += padded.map { inline(it) }
        i++
    }
    blocks += MdBlock.Table(header, aligns, rows)
    return i
}

private fun startsBlock(line: String): Boolean =
    isFence(line) || HEADING.matches(line) || RULE.matches(line) || QUOTE.matches(line) ||
        BULLET.matches(line) || ORDERED.matches(line)

// ---------------------------------------------------------------- 行内解析

private const val ESCAPABLE = "\\`*_[]()#+-.!~>{}"

/** 行内样式是嵌套的（粗体里还能有代码），所以这里递归下降；深度上限防畸形输入爆栈。 */
private fun inline(text: String, depth: Int = 0): List<MdRun> {
    if (text.isEmpty()) return emptyList()
    if (depth >= 8) return listOf(MdRun(text))
    val out = ArrayList<MdRun>()
    val plain = StringBuilder()

    fun flush() {
        if (plain.isNotEmpty()) {
            out += MdRun(plain.toString())
            plain.setLength(0)
        }
    }

    fun emitNested(inner: String, transform: (MdRun) -> MdRun) {
        flush()
        for (run in inline(inner, depth + 1)) out += transform(run)
    }

    var i = 0
    while (i < text.length) {
        val c = text[i]

        if (c == '\\' && i + 1 < text.length && text[i + 1] in ESCAPABLE) {
            plain.append(text[i + 1])
            i += 2
            continue
        }

        if (c == '`') {
            val end = findClose(text, "`", i + 1, sameCharRun = false)
            if (end > i + 1) {
                // 代码片段内的反斜杠和星号都是字面量，不再二次解析。
                flush()
                out += MdRun(text.substring(i + 1, end), code = true)
                i = end + 1
                continue
            }
        }

        if (c == '~' && i + 1 < text.length && text[i + 1] == '~') {
            val end = findClose(text, "~~", i + 2, sameCharRun = false)
            if (end > i + 2 && text.substring(i + 2, end).isNotBlank()) {
                emitNested(text.substring(i + 2, end)) { it.copy(strike = true) }
                i = end + 2
                continue
            }
        }

        if (c == '*' || c == '_') {
            // 两字符标记优先，否则 `**x**` 会被当成两个空斜体。
            if (i + 1 < text.length && text[i + 1] == c) {
                val end = findClose(text, "$c$c", i + 2, sameCharRun = false)
                if (end > i + 2 && text.substring(i + 2, end).isNotBlank()) {
                    emitNested(text.substring(i + 2, end)) { it.copy(bold = true) }
                    i = end + 2
                    continue
                }
            }
            // `snake_case` 里的下划线不该变成斜体。
            val intraWord = c == '_' && i > 0 && text[i - 1].isLetterOrDigit()
            if (!intraWord) {
                val end = findClose(text, c.toString(), i + 1, sameCharRun = true)
                val opens = i + 1 < text.length && !text[i + 1].isWhitespace()
                if (end > i + 1 && opens && !text[end - 1].isWhitespace()) {
                    emitNested(text.substring(i + 1, end)) { it.copy(italic = true) }
                    i = end + 1
                    continue
                }
            }
        }

        if (c == '[') {
            val close = text.indexOf(']', i + 1)
            if (close > i + 1 && close + 1 < text.length && text[close + 1] == '(') {
                val closeParen = text.indexOf(')', close + 2)
                if (closeParen > close + 2) {
                    val url = text.substring(close + 2, closeParen).trim()
                    if (url.isNotEmpty()) {
                        emitNested(text.substring(i + 1, close)) { it.copy(link = url) }
                        i = closeParen + 1
                        continue
                    }
                }
            }
        }

        // 没配上对的标记按普通字符输出，字形一个不丢。
        plain.append(c)
        i++
    }
    flush()
    return merge(out)
}

/** 找配对标记；忽略被反斜杠转义的，[sameCharRun] 用来跳过 `**` 里单个 `*` 的误配。 */
private fun findClose(text: String, delim: String, from: Int, sameCharRun: Boolean): Int {
    var idx = text.indexOf(delim, from)
    while (idx >= 0) {
        val escaped = countBackslashes(text, idx) % 2 == 1
        val inRun = sameCharRun && delim.length == 1 &&
            ((idx + 1 < text.length && text[idx + 1] == delim[0]) ||
                (idx > 0 && text[idx - 1] == delim[0]))
        if (!escaped && !inRun) return idx
        idx = text.indexOf(delim, idx + 1)
    }
    return -1
}

private fun countBackslashes(text: String, at: Int): Int {
    var n = 0
    var k = at - 1
    while (k >= 0 && text[k] == '\\') {
        n++
        k--
    }
    return n
}

/** 相邻同样式片段合并，少给 Compose 塞 SpanStyle。 */
private fun merge(runs: List<MdRun>): List<MdRun> {
    if (runs.size <= 1) return runs.filter { it.text.isNotEmpty() }
    val out = ArrayList<MdRun>(runs.size)
    for (run in runs) {
        if (run.text.isEmpty()) continue
        val last = out.lastOrNull()
        if (last != null && last.bold == run.bold && last.italic == run.italic &&
            last.code == run.code && last.strike == run.strike && last.link == run.link
        ) {
            out[out.size - 1] = last.copy(text = last.text + run.text)
        } else {
            out += run
        }
    }
    return out
}
