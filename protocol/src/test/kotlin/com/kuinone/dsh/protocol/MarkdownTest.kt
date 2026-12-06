package com.kuinone.dsh.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 解析器行为用例。断言的期望值都是「手表上应该看到的样子」，
 * 所以多数用例直接比对整个块列表，样式变化会被立刻发现。
 */
class MarkdownTest {

    @Test
    fun `headings keep level and inline marks`() {
        val blocks = parseMarkdown("# 标题一\n\n### 三级 **粗**\n\n#### 四级")
        assertEquals(3, blocks.size)
        assertEquals(MdBlock.Heading(1, listOf(MdRun("标题一"))), blocks[0])
        assertEquals(
            MdBlock.Heading(3, listOf(MdRun("三级 "), MdRun("粗", bold = true))),
            blocks[1],
        )
        assertEquals(MdBlock.Heading(4, listOf(MdRun("四级"))), blocks[2])
    }

    @Test
    fun `unordered list accepts three markers`() {
        val blocks = parseMarkdown("- 一\n* 二\n+ 三")
        assertEquals(1, blocks.size)
        assertEquals(
            MdBlock.Bullets(
                items = listOf(listOf(MdRun("一")), listOf(MdRun("二")), listOf(MdRun("三"))),
                ordered = false,
            ),
            blocks[0],
        )
    }

    @Test
    fun `ordered list keeps start number and paren form`() {
        val dotted = parseMarkdown("3. 甲\n4. 乙")
        assertEquals(
            MdBlock.Bullets(listOf(listOf(MdRun("甲")), listOf(MdRun("乙"))), ordered = true, start = 3),
            dotted[0],
        )

        val paren = parseMarkdown("1) 第一步\n2) 第二步")
        assertEquals(
            MdBlock.Bullets(listOf(listOf(MdRun("第一步")), listOf(MdRun("第二步"))), ordered = true, start = 1),
            paren[0],
        )
    }

    @Test
    fun `list item continuation line joins the item`() {
        val blocks = parseMarkdown("- 第一项\n  接着说\n- 第二项")
        assertEquals(
            MdBlock.Bullets(listOf(listOf(MdRun("第一项 接着说")), listOf(MdRun("第二项"))), ordered = false),
            blocks[0],
        )
    }

    @Test
    fun `fenced code keeps language and raw body`() {
        val blocks = parseMarkdown("```kotlin\nval a = 1\n\n**不是粗体**\n```")
        assertEquals(1, blocks.size)
        assertEquals(MdBlock.Code("kotlin", "val a = 1\n\n**不是粗体**"), blocks[0])
    }

    @Test
    fun `unclosed fence swallows the rest as code`() {
        val blocks = parseMarkdown("说明\n```\nline1\nline2")
        assertEquals(2, blocks.size)
        assertEquals(MdBlock.Paragraph(listOf(MdRun("说明"))), blocks[0])
        assertEquals(MdBlock.Code(null, "line1\nline2"), blocks[1])
    }

    @Test
    fun `quote merges consecutive lines`() {
        val blocks = parseMarkdown("> 第一行\n> 第二行\n\n普通段落")
        assertEquals(2, blocks.size)
        assertEquals(MdBlock.Quote(listOf(MdRun("第一行 第二行"))), blocks[0])
        assertEquals(MdBlock.Paragraph(listOf(MdRun("普通段落"))), blocks[1])
    }

    @Test
    fun `rule accepts three spellings`() {
        val blocks = parseMarkdown("---\n\n***\n\n___")
        assertEquals(3, blocks.size)
        assertTrue(blocks.all { it == MdBlock.Rule })
    }

    @Test
    fun `inline styles render side by side`() {
        val blocks = parseMarkdown("**粗** 和 *斜* 与 `码` 以及 ~~删~~ 还有 [站点](https://example.com)")
        assertEquals(
            MdBlock.Paragraph(
                listOf(
                    MdRun("粗", bold = true),
                    MdRun(" 和 "),
                    MdRun("斜", italic = true),
                    MdRun(" 与 "),
                    MdRun("码", code = true),
                    MdRun(" 以及 "),
                    MdRun("删", strike = true),
                    MdRun(" 还有 "),
                    MdRun("站点", link = "https://example.com"),
                ),
            ),
            blocks[0],
        )
    }

    @Test
    fun `inline nesting keeps bold around code`() {
        val blocks = parseMarkdown("**外层 `内层` 收尾**")
        assertEquals(
            MdBlock.Paragraph(
                listOf(
                    MdRun("外层 ", bold = true),
                    MdRun("内层", bold = true, code = true),
                    MdRun(" 收尾", bold = true),
                ),
            ),
            blocks[0],
        )
    }

    @Test
    fun `double underscore is bold`() {
        val blocks = parseMarkdown("__粗__ 与 _斜_ 以及 snake_case_name")
        assertEquals(
            MdBlock.Paragraph(
                listOf(
                    MdRun("粗", bold = true),
                    MdRun(" 与 "),
                    MdRun("斜", italic = true),
                    MdRun(" 以及 snake_case_name"),
                ),
            ),
            blocks[0],
        )
    }

    @Test
    fun `soft line breaks join into one paragraph`() {
        val blocks = parseMarkdown("第一行\n第二行\n\n第二段")
        assertEquals(2, blocks.size)
        assertEquals(MdBlock.Paragraph(listOf(MdRun("第一行 第二行"))), blocks[0])
        assertEquals(MdBlock.Paragraph(listOf(MdRun("第二段"))), blocks[1])
    }

    @Test
    fun `backslash escapes stay literal`() {
        val blocks = parseMarkdown("\\*不是斜体\\* 和 \\`反引号")
        assertEquals(MdBlock.Paragraph(listOf(MdRun("*不是斜体* 和 `反引号"))), blocks[0])
    }

    @Test
    fun `unpaired markers are kept verbatim`() {
        assertEquals(MdBlock.Paragraph(listOf(MdRun("**未闭合"))), parseMarkdown("**未闭合")[0])
        assertEquals(MdBlock.Paragraph(listOf(MdRun("[半截"))), parseMarkdown("[半截")[0])
        assertEquals(MdBlock.Paragraph(listOf(MdRun("~~删"))), parseMarkdown("~~删")[0])
    }

    @Test
    fun `styling pass never drops characters`() {
        // 半截标记 + 中文混排：拼回来的可见文本必须与输入逐字节一致。
        val inputs = listOf(
            "**a b",
            "*a b",
            "_a b",
            "`a b",
            "[a b]",
            "~~a",
            "a * b",
            "a_b_c",
        )
        for (input in inputs) {
            val text = parseMarkdown(input)
                .flatMap { block ->
                    when (block) {
                        is MdBlock.Paragraph -> block.runs
                        is MdBlock.Quote -> block.runs
                        is MdBlock.Heading -> block.runs
                        is MdBlock.Bullets -> block.items.flatten()
                        else -> emptyList()
                    }
                }
                .joinToString("") { it.text }
            assertEquals("丢字: $input", input, text)
        }
    }

    @Test
    fun `empty input yields no blocks`() {
        assertEquals(emptyList<MdBlock>(), parseMarkdown(""))
        assertEquals(emptyList<MdBlock>(), parseMarkdown("   \n\n\t\n"))
    }

    @Test
    fun `hostile input never throws`() {
        // 流式输出会喂来半截标记；这里把最容易触发配对搜索的符号堆上去。
        val nasty = listOf(
            "**".repeat(5_000),
            "*".repeat(20_000),
            "_".repeat(20_000),
            "`".repeat(20_000),
            "[".repeat(20_000),
            "~~".repeat(5_000),
            "```".repeat(1_000),
            "- ".repeat(5_000),
            "> ".repeat(5_000),
            "#".repeat(10_000),
            "\u0000\u0001\ufffd",
            "**a*".repeat(5_000),
            "[文字](".repeat(5_000),
        )
        for (input in nasty) {
            // 只要不抛异常即可；顺便确认没有被整个吞掉。
            val blocks = parseMarkdown(input)
            assertTrue("解析结果不能为空: ${input.take(8)}", blocks.isNotEmpty())
        }
    }

    @Test
    fun `long document parses in one pass`() {
        val doc = (1..500).joinToString("\n\n") { i ->
            "## 第 $i 节\n- 要点 `$i`\n- **强调**"
        }
        val blocks = parseMarkdown(doc)
        assertEquals(500 * 2, blocks.size)
        assertEquals(MdBlock.Heading(2, listOf(MdRun("第 1 节"))), blocks[0])
    }
}
