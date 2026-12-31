package dittotrace.model

import kotlin.math.sign
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NamesTest {
    @Test
    fun generatedNetNamesUseReservedPrefixes() {
        assertTrue(isGeneratedNetName("unconnected-(VD1A-A-Pad2)") && isGeneratedNetName("Net-(VD1-Pad2)"))
        assertFalse(isGeneratedNetName("/Net-(A)/SIG") || isGeneratedNetName("MyNet-(U1-Pad2)") || isGeneratedNetName(""))
    }

    @Test
    fun stringEscape() {
        val cases = listOf("" to "", "abc" to "abc", "a/,b" to "a{slash},b", "a{b}c" to "a{b}c", "a{bc" to "a{bc", "abc}" to "abc}")
        for ((plain, escaped) in cases) {
            assertEquals(escaped, escaped(plain, EscapeFor.NET_NAME))
            assertEquals(plain, unescaped(escaped))
        }
        assertEquals("a\${slash}~{x}/", unescaped("a\${slash}~{x}{slash}"))
        assertEquals("{a/b", unescaped("{a{slash}b"))
        assertEquals("{A/B}", unescaped("{A{slash}B}"))
    }

    @Test
    fun regexEscapeKeepsOrdinaryCharacters() {
        assertEquals("DDR3_DQ0", escaped("DDR3_DQ0", EscapeFor.REGEX))
        assertEquals("\\+3\\.3V", escaped("+3.3V", EscapeFor.REGEX))
    }

    @Test
    fun overbarsGetBraces() {
        val cases = listOf(
            "~" to "~",
            "~RESET" to "~{RESET}",
            "~RD~/WR" to "~{RD}/WR",
            "~A B" to "~{A} B",
            "a~~b" to "a~b",
            "~{A}" to "~{A}",
        )
        for ((old, new) in cases) assertEquals(new, withBracedOverbars(old))
    }

    @Test
    fun trailingInt() {
        val cases = listOf("" to 0, "foo" to 0, "0" to 0, "42" to 42, "1001" to 1001, "Foo42" to 42, "12Foo42" to 42, "12Foo4.2" to 2)
        for ((text, number) in cases) assertEquals(number, trailingNumber(text), text)
    }

    @Test
    fun naturalNumberCompare() {
        // The order by case, and the order without it.
        val cases = listOf(
            "a b" to (-1 to -1), "b a" to (1 to 1), "a a" to (0 to 0), "a A" to (1 to 0), "A a" to (-1 to 0), "a " to (1 to 1),
            " a" to (-1 to -1),
            "1 " to (1 to 1), " 1" to (-1 to -1), "10 2" to (1 to 1), "2 10" to (-1 to -1), "2 2" to (0 to 0), "10 10" to (0 to 0),
            "01 1" to (0 to 0),
            "01a 1a" to (0 to 0), "01a 1b" to (-1 to -1), "01b 1a" to (1 to 1), "10_ten 2_two" to (1 to 1), "SYM1 sym2" to (-1 to -1),
            "sym2 SYM1" to (1 to 1), "a10b20c30 a10b20c31" to (-1 to -1), "a10b20c31 a10b20c30" to (1 to 1), "10UF 10UF" to (0 to 0),
            "u10 U10" to (1 to 0), "U10 u10" to (-1 to 0), "U10.1 U10.10" to (-1 to -1), "U10-1 U10-10" to (-1 to -1),
            "U10,1 U10,10" to (-1 to -1),
            "U10.A U10.a" to (-1 to 0), "U10-A U10-a" to (-1 to 0), "U10,A U10,a" to (-1 to 0),
        )
        for ((pair, order) in cases) {
            val (first, second) = pair.split(' ')
            val found = compareNatural(first, second) to compareNatural(first, second, ignoreCase = true)
            assertEquals(order, found, pair)
        }
        assertTrue(NATURAL_ORDER.compare("01", "1") < 0)
    }

    @Test
    fun valueCompare() {
        val cases = listOf(
            "100 10" to 1, "10K 1K" to 1, "10K 1K5" to 1, "10K 10,000" to 0, "1K5 1.5K" to 0, "1K5 1,5K" to 0, "K5 1K" to -1,
            "1K5 K55" to 1, "1R5 1.5" to 0, "1u5 1.5u" to 0, "1u5F 1.5uF" to 0, "2u2F 2.2uF" to 0, "1n5F 1.5nF" to 0, "12n1F 12.1nF" to 0,
            "5p6F 5.6pF" to 0, "1µ5 1u5" to 0, "1,234.5 1234.5" to 0, "1.234.567 1234567" to 0,
        )
        for ((pair, order) in cases) pair.split(' ').let { (a, b) -> assertEquals(order, compareValues(a, b), pair) }
    }

    @Test
    fun valueCompareAlphanumericIdentifiers() {
        for ((a, b) in listOf("T9G" to "1", "1182T117P" to "9999", "G4W" to "F1")) assertEquals(1, compareValues(a, b).sign, "$a $b")
    }

    @Test
    fun numbersOfValues() {
        val cases = listOf("4K7Ω" to 4700.0, "100" to 100.0, "10uF" to 10e-6, "0,125" to 0.125, "5m" to 5.0, "2.2M" to 2.2e6)
        for ((text, value) in cases) assertEquals(value, valueNumber(text) ?: 0.0, value * 1e-15, text)
        for (text in listOf("LM358", "10K resistor", "", "1.2.34")) assertNull(valueNumber(text), text)
    }

    @Test
    fun wildcards() {
        val matches = listOf("*" to "", "R*" to "R12", "?1" to "R1", "*_0402*" to "R_0402_1005", "a*b*c" to "aXbXbYc", "abc" to "abc")
        for ((pattern, text) in matches) assertTrue(matchesWildcards(pattern, text), "$pattern $text")
        for ((pattern, text) in listOf(
            "?" to "",
            "R?" to "R12",
            "a*c" to "ab",
            "abc" to "ABC",
        )) {
            assertFalse(matchesWildcards(pattern, text))
        }
        assertTrue(matchesWildcards("ab*", "ABC", ignoreCase = true))
    }

    @Test
    fun basicCase() {
        val cases = listOf(
            Triple("", 1, 0) to null, Triple("", -1, 1) to null, Triple("1", 1, 0) to "2", Triple("1", 9, 0) to "10",
            Triple("2", -1, 0) to "1",
            Triple("10", -1, 0) to "9", Triple("0", -1, 0) to null, Triple("1", 1, 1) to null, Triple("01", 1, 0) to "02",
            Triple("A", 1, 0) to "B",
            Triple("E", -1, 0) to "D", Triple("H", 1, 0) to "J", Triple("J", -1, 0) to "H", Triple("I", 1, 0) to "J",
            Triple("I", -1, 0) to "H",
            Triple("Z", 1, 0) to "AA", Triple("ABB", 1, 0) to null, Triple("A-1", 1, 0) to "A-2", Triple("A-1", 1, 1) to "B-1",
            Triple("A12", 1, 0) to "A13", Triple("A12", -1, 0) to "A11", Triple("A12", 1, 1) to "B12", Triple("A12", -1, 1) to null,
            Triple("010", -1, 0) to "009", Triple("01", 1000, 0) to "1001", Triple("1", 1, Int.MAX_VALUE) to null,
            Triple("Ω1", 1, 0) to "Ω2", Triple("Aé1", 1, 1) to "Bé1", Triple("a", 1, 0) to "b",
        )
        for ((case, expected) in cases) {
            case.let { (name, by, part) ->
                assertEquals(expected, Increments().increment(name, by, part), "$case")
            }
        }
    }

    @Test
    fun alphabeticIndexes() {
        for ((text, index) in listOf("A" to 0, "B" to 1, "Y" to 19, "AA" to 20, "AY" to 39)) {
            assertEquals(index, lettersToIndex(text, CLEAR_LETTERS))
            assertEquals(text, indexToLetters(index, CLEAR_LETTERS))
        }
        assertEquals(-1, lettersToIndex("O", CLEAR_LETTERS))
        for ((text, index) in listOf("ZA" to 676, "ZZ" to 701, "AAA" to 702)) {
            assertEquals(index, lettersToIndex(text, ALL_LETTERS))
            assertEquals(text, indexToLetters(index, ALL_LETTERS))
        }
        assertEquals("BA", indexToLetters(26, ALL_LETTERS, startsWithoutZero = false))
    }

    @Test
    fun getRefDesPrefix() {
        val cases = listOf(
            "" to "", "U" to "U", "1" to "", "IC" to "IC", "U1" to "U", "IC21" to "IC", "U1000" to "U", "U1U2" to "U1U",
            "R?" to "R",
        )
        for ((reference, prefix) in cases) assertEquals(prefix, referencePrefix(reference))
        assertEquals(listOf(21, -1, -1), listOf("IC21", "IC", "U1A").map(::referenceNumber))
    }

    @Test
    fun rangesStayWithinOneSuffix() {
        val references = listOf("R1", "R2", "R3").flatMap { listOf(SuffixedReference(it, "_M1"), SuffixedReference(it, "_M2")) }
        assertEquals("R1_M1-R3_M1, R1_M2-R3_M2", listReferences(references, ", ", "-"))
        val plain = listOf("C1", "C2", "C4", "R1", "R2", "R3").map { SuffixedReference(it, "") }
        assertEquals("C1, C2, C4, R1-R3", listReferences(plain, ", ", "-"))
        assertEquals("C1, C2, C4, R1, R2, R3", listReferences(plain, ", ", ""))
    }

    @Test
    fun nonAsciiParts() {
        val increments = Increments()
        assertEquals("2あ", increments.increment("1あ", 1, 0))
        assertEquals("あ2", increments.increment("あ1", 1, 0))
        assertNull(increments.increment("あ1", 1, 1))
        assertNull(increments.increment("１", 1, 0))
        assertEquals("B-１", increments.increment("A-１", 1, 0))
    }
}
