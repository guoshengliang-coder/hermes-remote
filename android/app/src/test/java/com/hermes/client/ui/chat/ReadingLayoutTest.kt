package com.hermes.client.ui.chat

import androidx.compose.ui.unit.dp
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadingLayoutTest {
    private fun parse(text: String) = MarkdownParser(GFMFlavourDescriptor()).buildMarkdownTreeFromString(text)

    @Test fun onlyStandaloneEmphasisGetsHeadingSpacing() {
        val root = parse("Intro\n\nPart **one**\n\n**Next**\n\nDetails\n\nEnd")
        val paragraphs = root.children.filter { it.type == MarkdownElementTypes.PARAGRAPH }
        assertEquals(listOf(false, false, true, false, false), paragraphs.map(::standaloneEmphasis))
    }

    @Test fun scrollableColumnsDoNotMakeTheViewportWide() {
        val phone = ChatTableMetrics(360.dp, 660.dp)
        assertEquals(660.dp, phone.width)
        assertEquals(10.dp, phone.padding)
        val wide = ChatTableMetrics(676.dp, 220.dp)
        assertEquals(676.dp, wide.width)
        assertEquals(16.dp, wide.padding)
    }

    @Test fun tableWidthExpandsOnlyWhenColumnsNeedIt() {
        for (n in 2..7) {
            val header = List(n) { "a\\|b" }.joinToString(" | ")
            val separator = List(n) { "---" }.joinToString(" | ")
            val table = parse("| $header |\n| $separator |\n| $header |").children.first()
            assertEquals(maxOf(612, 110 * n).dp, readingTableWidth(table))
        }
    }

    @Test fun statusLayoutLeavesOtherTablesAlone() {
        fun length(title: String, label: String): Int? {
            val text = "| 能力 | $title |\n|---|---|\n| $label | 已实现 |"
            return statusLabelLength(text, parse(text).children.first())
        }
        assertEquals(4, length("当前状态", "主题适配"))
        assertNull(length("金额", "主题适配"))
        assertNull(length("Status", "Long descriptive text"))
        assertEquals(0.32f, statusColumnFraction(676f, 153f))
        assertEquals(0.5f, statusColumnFraction(350f, 153f))
        assertEquals(0.5f, statusColumnFraction(676f, 330f))
    }
}
