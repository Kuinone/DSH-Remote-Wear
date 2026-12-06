package com.kuinone.dsh.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.kuinone.dsh.protocol.MdBlock
import com.kuinone.dsh.protocol.MdRun
import com.kuinone.dsh.protocol.parseMarkdown

/**
 * 渲染 AI 回答里的 Markdown。
 *
 * 块级样式自己拼（Column + Row），只把行内样式交给 AnnotatedString：手表上列表项高度和
 * 间距必须可控，而 SpanStyle 管不了段间距。解析结果按原文做 key 记住，流式输出每来一段
 * 只重排一次，不会在每次重组时重新解析。
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    base: TextStyle = MaterialTheme.typography.bodySmall,
    color: Color = LocalContentColor.current,
    codeBackground: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
) {
    val blocks = remember(markdown) { parseMarkdown(markdown) }
    if (blocks.isEmpty()) return

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (block in blocks) {
            when (block) {
                is MdBlock.Paragraph -> BodyText(block.runs, base, color, codeBackground)

                is MdBlock.Heading -> BodyText(
                    runs = block.runs,
                    style = headingStyle(base, block.level),
                    color = color,
                    codeBackground = codeBackground,
                )

                is MdBlock.Bullets -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    block.items.forEachIndexed { index, item ->
                        ListRow(
                            marker = if (block.ordered) "${block.start + index}. " else "• ",
                            runs = item,
                            base = base,
                            color = color,
                            codeBackground = codeBackground,
                        )
                    }
                }

                is MdBlock.Code -> CodeBlock(block, base, color, codeBackground)

                is MdBlock.Quote -> QuoteBlock(block.runs, base, color, codeBackground)

                is MdBlock.Table -> TableBlock(block, base, color, codeBackground)

                MdBlock.Rule -> Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(color.copy(alpha = 0.25f)),
                )
            }
        }
    }
}

/**
 * GFM 表格。
 *
 * 400 px 的圆屏放不下真正的表格：3 列以内画成等宽网格（列对齐来自分隔行），更多列时改为
 * 「首列当标题、其余列名: 值」的堆叠卡片，保证长表格仍然读得下去，也不会撑破屏幕宽度。
 */
@Composable
private fun TableBlock(
    table: MdBlock.Table,
    base: TextStyle,
    color: Color,
    codeBackground: Color,
) {
    val columns = table.header.size
    if (columns == 0) return
    val headerStyle = base.copy(fontWeight = FontWeight.Bold)
    val hairline = color.copy(alpha = 0.2f)
    val muted = color.copy(alpha = 0.65f)

    if (columns <= 3) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(codeBackground, RoundedCornerShape(8.dp))
                .padding(horizontal = 6.dp, vertical = 4.dp),
        ) {
            Row(Modifier.fillMaxWidth()) {
                table.header.forEachIndexed { index, cell ->
                    Box(
                        Modifier.weight(1f).padding(horizontal = 2.dp),
                        contentAlignment = alignmentOf(table.aligns, index),
                    ) { BodyText(cell, headerStyle, color, codeBackground) }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(hairline))
            table.rows.forEach { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    row.forEachIndexed { index, cell ->
                        Box(
                            Modifier.weight(1f).padding(horizontal = 2.dp),
                            contentAlignment = alignmentOf(table.aligns, index),
                        ) { BodyText(cell, base, muted, codeBackground) }
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(hairline.copy(alpha = 0.1f)))
            }
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        table.rows.forEach { row ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(codeBackground, RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                BodyText(row.firstOrNull().orEmpty(), headerStyle, color, codeBackground)
                val limit = minOf(columns, 4)
                for (index in 1 until limit) {
                    Row {
                        Box(Modifier.weight(1f)) {
                            BodyText(table.header[index], base, muted, codeBackground)
                        }
                        Box(Modifier.weight(1.4f)) {
                            BodyText(row.getOrNull(index).orEmpty(), base, color, codeBackground)
                        }
                    }
                }
                if (columns > 4) {
                    androidx.wear.compose.material3.Text(
                        text = "还有 ${columns - 4} 列未显示",
                        style = base,
                        color = muted,
                    )
                }
            }
        }
    }
}

private fun alignmentOf(aligns: List<com.kuinone.dsh.protocol.MdAlign>, index: Int) =
    when (aligns.getOrNull(index) ?: com.kuinone.dsh.protocol.MdAlign.LEFT) {
        com.kuinone.dsh.protocol.MdAlign.LEFT -> androidx.compose.ui.Alignment.CenterStart
        com.kuinone.dsh.protocol.MdAlign.CENTER -> androidx.compose.ui.Alignment.Center
        com.kuinone.dsh.protocol.MdAlign.RIGHT -> androidx.compose.ui.Alignment.CenterEnd
    }

/** 标题只放大字号和加粗，字体族沿用正文，避免和列表项的视觉层次打架。 */
private fun headingStyle(base: TextStyle, level: Int): TextStyle {
    val factor = when (level) {
        1 -> 1.25f
        2 -> 1.15f
        3 -> 1.05f
        else -> 1.0f
    }
    return base.copy(
        fontSize = if (base.fontSize.isSpecified) base.fontSize * factor else base.fontSize,
        lineHeight = if (base.lineHeight.isSpecified) base.lineHeight * factor else base.lineHeight,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun BodyText(
    runs: List<MdRun>,
    style: TextStyle,
    color: Color,
    codeBackground: Color,
) {
    if (runs.isEmpty()) return
    val linkColor = MaterialTheme.colorScheme.primary
    Text(
        text = buildAnnotatedString {
            for (run in runs) withStyle(spanOf(run, linkColor, codeBackground)) { append(run.text) }
        },
        style = style,
        color = color,
    )
}

/** 一个 MdRun 对应一条 SpanStyle；代码优先于其他标记，否则反色背景里再叠字重会花掉。 */
private fun spanOf(run: MdRun, linkColor: Color, codeBackground: Color): SpanStyle {
    val decoration = when {
        run.strike && run.link != null -> TextDecoration.combine(
            listOf(TextDecoration.LineThrough, TextDecoration.Underline),
        )
        run.strike -> TextDecoration.LineThrough
        run.link != null -> TextDecoration.Underline
        else -> null
    }
    return SpanStyle(
        color = if (run.link != null) linkColor else Color.Unspecified,
        background = if (run.code) codeBackground else Color.Unspecified,
        fontWeight = if (run.bold) FontWeight.Bold else null,
        fontStyle = if (run.italic) FontStyle.Italic else null,
        fontFamily = if (run.code) FontFamily.Monospace else null,
        textDecoration = decoration,
    )
}

/** 标记占左列，正文占右列——换行自动对齐到正文起点，就是悬挂缩进。 */
@Composable
private fun ListRow(
    marker: String,
    runs: List<MdRun>,
    base: TextStyle,
    color: Color,
    codeBackground: Color,
) {
    Row(Modifier.fillMaxWidth()) {
        Text(text = marker, style = base, color = color, maxLines = 1, softWrap = false)
        Spacer(Modifier.width(4.dp))
        Box(Modifier.weight(1f)) {
            BodyText(runs, base, color, codeBackground)
        }
    }
}

/** 代码块横向滚动：手表宽度放不下长行，换行会把代码折得没法读。 */
@Composable
private fun CodeBlock(
    block: MdBlock.Code,
    base: TextStyle,
    color: Color,
    codeBackground: Color,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(codeBackground, RoundedCornerShape(8.dp))
            .padding(8.dp)
            .horizontalScroll(rememberScrollState()),
    ) {
        Text(
            text = block.text,
            style = base.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = if (base.fontSize.isSpecified) base.fontSize * 0.9f else base.fontSize,
            ),
            color = color,
        )
    }
}

/**
 * 引用用 drawBehind 画 2dp 竖线，而不是 Row + fillMaxHeight：
 * 后者要靠 intrinsic 高度撑开，在懒加载列表里测量成本比直接画高。
 */
@Composable
private fun QuoteBlock(
    runs: List<MdRun>,
    base: TextStyle,
    color: Color,
    codeBackground: Color,
) {
    val barColor = color
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                drawRect(
                    color = barColor.copy(alpha = 0.4f),
                    topLeft = Offset.Zero,
                    size = Size(2.dp.toPx(), size.height),
                )
            }
            .padding(start = 8.dp),
    ) {
        BodyText(runs, base, color, codeBackground)
    }
}
