package com.kuinone.dsh.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTableTest {

    private fun blocks(markdown: String) = parseMarkdown(markdown)

    private fun onlyTable(markdown: String): MdBlock.Table {
        val table = blocks(markdown).filterIsInstance<MdBlock.Table>().singleOrNull()
        requireNotNull(table) { "expected one table in ${blocks(markdown)}" }
        return table
    }

    private fun cellText(cell: List<MdRun>) = cell.joinToString("") { it.text }

    @Test
    fun parsesHeaderAndRows() {
        val table = onlyTable(
            """
            | 项目 | 上限 |
            | --- | --- |
            | 明文 | 4 MiB |
            | 头 | 17 B |
            """.trimIndent(),
        )
        assertEquals(2, table.header.size)
        assertEquals(listOf("项目", "上限"), table.header.map(::cellText))
        assertEquals(2, table.rows.size)
        assertEquals(listOf("明文", "4 MiB"), table.rows[0].map(::cellText))
        assertEquals(listOf("头", "17 B"), table.rows[1].map(::cellText))
    }

    @Test
    fun readsColumnAlignment() {
        val table = onlyTable(
            """
            | a | b | c | d |
            | --- | :---: | ---: | :-- |
            | 1 | 2 | 3 | 4 |
            """.trimIndent(),
        )
        assertEquals(
            listOf(MdAlign.LEFT, MdAlign.CENTER, MdAlign.RIGHT, MdAlign.LEFT),
            table.aligns,
        )
    }

    @Test
    fun acceptsRowsWithoutOuterPipes() {
        val table = onlyTable(
            """
            项目 | 上限
            --- | ---
            明文 | 4 MiB
            """.trimIndent(),
        )
        assertEquals(2, table.header.size)
        assertEquals(listOf("明文", "4 MiB"), table.rows[0].map(::cellText))
    }

    @Test
    fun keepsEscapedPipes() {
        val table = onlyTable(
            """
            | 命令 | 用途 |
            | --- | --- |
            | a \| b | 管道 |
            """.trimIndent(),
        )
        assertEquals(2, table.rows[0].size)
        assertEquals("a | b", cellText(table.rows[0][0]))
    }

    @Test
    fun padsShortRowsAndDropsExtraCells() {
        val table = onlyTable(
            """
            | a | b | c |
            | --- | --- | --- |
            | 1 |
            | 1 | 2 | 3 | 4 |
            """.trimIndent(),
        )
        assertEquals(3, table.header.size)
        assertEquals(listOf("1", "", ""), table.rows[0].map(::cellText))
        assertEquals(listOf("1", "2", "3"), table.rows[1].map(::cellText))
    }

    @Test
    fun pipeLineWithoutDividerStaysAParagraph() {
        val parsed = blocks("这不是表格 | 只是正文\n下一行继续")
        assertTrue(parsed.none { it is MdBlock.Table })
        val text = parsed.filterIsInstance<MdBlock.Paragraph>().joinToString("") { block ->
            block.runs.joinToString("") { it.text }
        }
        assertTrue(text.contains("这不是表格 | 只是正文"))
    }

    @Test
    fun tableSurvivesSurroundingText() {
        val parsed = blocks(
            """
            开头一句。

            | a | b |
            | --- | --- |
            | 1 | 2 |

            结尾一句。
            """.trimIndent(),
        )
        assertEquals(1, parsed.count { it is MdBlock.Table })
        assertEquals(2, parsed.count { it is MdBlock.Paragraph })
    }
}
