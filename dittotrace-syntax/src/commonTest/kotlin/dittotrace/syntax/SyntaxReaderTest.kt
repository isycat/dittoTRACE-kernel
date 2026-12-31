package dittotrace.syntax

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private val WORDS = Keywords("symbol", "nested", "layer")

private fun reader(text: String) = SyntaxReader(text.encodeToByteArray(), WORDS)

/** Every token as its kind and its text. */
private fun tokens(text: String) = with(reader(text)) {
    generateSequence { if (next() == Token.END) null else token to text() }.toList()
}

class SyntaxReaderTest {
    @Test
    fun blanksHoldNoTokens() {
        assertEquals(emptyList(), tokens(""))
        assertEquals(emptyList(), tokens("  \n\t\r\u0000 "))
    }

    @Test
    fun everyKindOfToken() {
        val expected = listOf(
            Token.OPEN to "(", Token.WORD to "symbol", Token.STRING to "string", Token.NUMBER to "42", Token.NUMBER to "3.14",
            Token.OPEN to "(", Token.WORD to "nested", Token.NUMBER to "4", Token.OPEN to "(", Token.CLOSE to ")", Token.CLOSE to ")",
            Token.CLOSE to ")",
        )
        assertEquals(expected, tokens("(symbol \"string\" 42 3.14 (nested 4 ()))"))
    }

    @Test
    fun wordsThatLookLikeNumbers() {
        val words = listOf("-", "+", ".", "1e", "1e+", "5.F", "1.2.3", "0x10", "3f2a")
        assertEquals(words.map { Token.WORD to it }, tokens(words.joinToString(" ")))
        val numbers = listOf("-1", "+1", ".5", "5.", "1e5", "-1.5E-03")
        assertEquals(numbers.map { Token.NUMBER to it }, tokens(numbers.joinToString(" ")))
    }

    @Test
    fun keywordsAreFoundByTheirSpelling() {
        val reader = reader("nested \"nested\" nestedd layer")
        val found = List(4) { reader.next().let { reader.keyword } }
        assertEquals(listOf(1, Keywords.NONE, Keywords.NONE, 2), found)
    }

    @Test
    fun barsAreTokensOnlyInNewerFiles() {
        assertEquals(listOf(Token.BAR to "|", Token.WORD to "a", Token.BAR to "|"), tokens("|a|"))
        val older = reader("|a|").apply { hasBars = false }
        assertEquals(Token.WORD, older.next())
        assertEquals("|a|", older.text())
    }

    @Test
    fun escapesInStrings() {
        assertEquals("a\"b\\c\n\r\t\u0007\u0008\u000c\u000b", tokens(""" "a\"b\\c\n\r\t\a\b\f\v" """).single().second)
        assertEquals("ABAx0z", tokens(""" "\x41\102\x41\x0z" """).single().second.replace("\u0000", "x0"))
        assertEquals("xg", tokens(""" "\xg" """).single().second)
        assertEquals("Ω — é", tokens("\"Ω — é\"").single().second)
    }

    @Test
    fun commentsTakeWholeLines() {
        assertEquals(listOf(Token.WORD to "a", Token.WORD to "b#c", Token.WORD to "#d"), tokens("# one ( \"\n  # two\na b#c #d"))
    }

    @Test
    fun skippingAListLeavesTheReaderAfterIt() {
        val reader = reader("(symbol (nested \")\" (a)) 1) layer")
        reader.next()
        reader.skipList()
        assertEquals(Token.WORD, reader.next())
        assertEquals("layer", reader.text())
    }

    @Test
    fun errorsSayWhere() {
        val error = assertFailsWith<SyntaxError> { tokens("(symbol\n  \"open\n)") }
        assertEquals(2 to 4, error.line to error.column)
        assertFailsWith<SyntaxError> { reader("(symbol").apply { next() }.skipList() }
        assertFailsWith<SyntaxError> { reader("symbol").apply { next() }.double() }
    }
}
