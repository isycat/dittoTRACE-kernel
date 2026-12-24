package dittotrace.drawing

import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarkupTest {
    @Test
    fun parse() {
        val cases = listOf(
            "A normal string" to "'A normal string'",
            "_{A subscript String}" to "_['A subscript String']",
            "^{A superscript String}" to "^['A superscript String']",
            "~{An overbar String}" to "~['An overbar String']",
            "~{An incomplete markup" to "'~{An incomplete markup'",
            "A string ~{overbar}" to "'A string '~['overbar']",
            "A string ~{incomplete markup" to "'A string ~{incomplete markup'",
            "A string ~{overbar} ~{incomplete markup" to "'A string '~['overbar']' ~{incomplete markup'",
            "A string ~{incomplete markup ~{overbar}" to "'A string ~{incomplete markup '~['overbar']",
            "" to "",
            "~{}a" to "'a'",
            "~{a^{b_{c}}d}" to "~['a'^['b'_['c']]'d']",
            "~{a{slash}b}c" to "~['a{slash}b']'c'",
            "~{a{b c}d}" to "~['a{b c']'d}'",
            "see http://a.b/~{c} now" to "'see '<http://a.b/~{c}>' now'",
            "~{http://x}" to "~['http://x']",
            "http:// x" to "'http:// x'",
        )
        for ((line, expected) in cases) assertEquals(expected, shown(line, parseMarkup(line)), line)
    }

    @Test
    fun manyOpenGroupsAreReadInOnePass() {
        val line = "~{".repeat(20_000)
        assertEquals("'$line'", shown(line, parseMarkup(line)))
    }

    @Test
    fun overbarMultipleSpacesWidth() {
        val size = Point(1000, 1000)
        val one = StrokeFont.layOut(" ", 0, 1, Point.ZERO, size, RunStyle.PLAIN).x
        assertTrue(one > 0)
        assertTrue(StrokeFont.layOut("     ", 0, 5, Point.ZERO, size, RunStyle.PLAIN).x > one)
        val texts = listOf("~{     }", "A ~{     }", "A ~{  B  }", "~{     } end", "/~{     }", "_{     }", "^{     }")
        for (text in texts) assertEquals(text, StrokeFont.wrapped(text, 100_000, size, 0, isBold = false, isItalic = false))
    }

    private fun shown(line: String, parts: List<Markup>): String = parts.joinToString("") { part ->
        when (part) {
            is Markup.Run -> line.substring(part.start, part.end).let { if (part.isLink) "<$it>" else "'$it'" }
            is Markup.Group -> "${part.kind.mark}[${shown(line, part.parts)}]"
        }
    }
}
