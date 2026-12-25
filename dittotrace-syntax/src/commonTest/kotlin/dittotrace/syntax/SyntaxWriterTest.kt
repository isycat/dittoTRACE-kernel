package dittotrace.syntax

import dittotrace.testkit.kicadFile
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

private val NO_WORDS = Keywords()

/** Writes the tokens of [file] again, making every number anew from its value. */
private fun rewritten(file: ByteArray, layout: Layout = Layout.PLAIN): String {
    val reader = SyntaxReader(file, NO_WORDS, hasBars = false)
    val writer = SyntaxWriter(layout)
    reader.next()
    while (reader.token != Token.END) {
        var isAhead = false
        when (reader.token) {
            Token.OPEN -> {
                val isNamed = reader.next() == Token.WORD
                writer.open(if (isNamed) reader.text() else "")
                isAhead = !isNamed
            }
            Token.CLOSE -> writer.close()
            Token.STRING -> writer.string(reader.text())
            Token.NUMBER -> writeNumber(reader, writer)
            else -> writer.word(reader.text())
        }
        if (!isAhead) reader.next()
    }
    return writer.finish().decodeToString()
}

private fun writeNumber(reader: SyntaxReader, writer: SyntaxWriter) {
    val text = reader.text()
    when {
        text != formatNumber(reader.double()) -> writer.word(text)
        abs(reader.double()) < 2000 && text.substringAfter('.', "").length <= 6 -> writer.units(reader.units(6), 6)
        else -> writer.number(reader.double())
    }
}

/** The first line that differs, to keep a failure short. */
private fun assertSameText(expected: String, actual: String, name: String) {
    if (expected == actual) return
    val line = expected.lineSequence().zip(actual.lineSequence()).indexOfFirst { (a, b) -> a != b }
    assertEquals(expected.lines().getOrNull(line), actual.lines().getOrNull(line), "$name, line ${line + 1}")
    assertEquals(expected.length, actual.length, name)
}

class SyntaxWriterTest {
    @Test
    fun filesKeepKicadsLayout() {
        val files = listOf(
            "qa/data/pcbnew/api_kitchen_sink.kicad_pcb",
            "qa/data/eeschema/api_kitchen_sink.kicad_sch",
            "qa/data/pcbnew/issue24211/issue24211.kicad_pcb",
            "demos/pic_programmer/pic_programmer.kicad_sch",
            "qa/data/pcbnew/multichannel_nested.kicad_pcb",
        )
        for (name in files) kicadFile(name).let { assertSameText(it.decodeToString(), rewritten(it), name) }
    }

    @Test
    fun filesAreLaidOutAsKicadDoes() {
        val names = listOf("Reverb_BTDR-1V#.kicad_mod", "group_and_image#.kicad_pcb") +
            "Samtec_HLE-133-02-xx-DV-PE-LC_2x33_P2.54mm_Horizontal#.kicad_mod"
        for (name in names.map { "qa/data/pcbnew/prettifier/$it" }) {
            val formatted = kicadFile(name.replace("#", "_formatted")).decodeToString()
            assertSameText(formatted, rewritten(kicadFile(name.replace("#", ""))), name)
        }
    }

    @Test
    fun rowsOfALibraryTableStayOnTheirLine() {
        val table = "(sym_lib_table\n\t(version 7)\n\t(lib (name \"a\") (type \"KiCad\") (uri \"b\") (options \"\") (descr \"\"))\n)\n"
        assertEquals(table, rewritten(table.encodeToByteArray(), Layout.LIBRARY_TABLE))
    }

    @Test
    fun compactTextKeepsItsFontOnOneLine() {
        val text = "(effects (font (size 1 1) (thickness 0.15)) (justify left))"
        val compact = "(effects\n\t(font (size 1 1) (thickness 0.15))\n\t(justify left)\n)\n"
        assertEquals(compact, rewritten(text.encodeToByteArray(), Layout.COMPACT_TEXT))
    }

    @Test
    fun pointsShareLinesAndLongListsWrap() {
        val points = List(9) { "(xy 10.5 -20.25)" }
        val expected = "(pts\n\t" + points.take(6).joinToString(" ") + "\n\t" + points.drop(6).joinToString(" ") + "\n)\n"
        assertEquals(expected, rewritten("(pts ${points.joinToString("")})".encodeToByteArray()))
        val words = List(4) { "\"${"a".repeat(28)}\"" }
        assertEquals(
            "(members ${words.take(3).joinToString(" ")}\n\t${words[3]}\n)\n",
            rewritten("(members ${words.joinToString(" ")})".encodeToByteArray()),
        )
    }

    @Test
    fun prettifyLongQuotedString() {
        val long = "A".repeat(1_100_000)
        val file = SyntaxWriter().apply {
            list("kicad_sch") {
                list("property") {
                    string("Description")
                    string(long)
                }
            }
        }.finish()
        assertEquals("(kicad_sch\n\t(property \"Description\" \"$long\")\n)\n", file.decodeToString())
    }

    @Test
    fun prettifyLargeImageData() {
        val line = "Qk".repeat(38)
        val file = SyntaxWriter().apply {
            list("image") { list("data") { repeat(30_000) { string(line) } } }
        }.finish()
        val reader = SyntaxReader(file, NO_WORDS, hasBars = false)
        assertEquals(30_000, generateSequence { if (reader.next() == Token.END) null else reader.token }.count { it == Token.STRING })
    }
}
