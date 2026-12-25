package dittotrace.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun pins(number: String) = StackedPins.parse(number).expanded()

class StackedPinsTest {
    @Test
    fun stackedPinNotationCommaInPlainNumberIsSinglePin() {
        val pins = StackedPins.parse("1,foo,bar,buz")
        assertTrue(pins.isValid)
        assertEquals(listOf("1,foo,bar,buz"), pins.expanded())
    }

    @Test
    fun stackedPinNotationEscapedCommaRoundTrips() {
        assertEquals("1\\,foo", StackedPins.escaped("1,foo"))
        assertEquals(listOf("1,foo", "2"), pins("[1\\,foo,2]"))
    }

    @Test
    fun stackedPinNotationEscapedDashIsLiteral() {
        assertEquals(listOf("A-B", "C"), pins("[A\\-B,C]"))
        assertEquals(listOf("1", "2", "3"), pins("[1-3]"))
        assertEquals(listOf("A1", "A2"), pins("[ A1 - A2 ]"))
    }

    @Test
    fun stackedPinNotationEscapeStackedPinItem() {
        val cases = listOf("A1" to "A1", "a,b" to "a\\,b", "a-b" to "a\\-b", "[x]" to "\\[x\\]", "a\\b" to "a\\\\b")
        for ((plain, escaped) in cases) assertEquals(escaped, StackedPins.escaped(plain))
    }

    @Test
    fun stackedPinNotationLegacyNotationUnchanged() {
        assertEquals(listOf("6", "7", "9", "10", "11"), pins("[6,7,9-11]"))
        assertEquals(5, StackedPins.parse("[6,7,9-11]").count)
    }

    @Test
    fun stackedPinNotationDisplaySplitPreservesRanges() {
        assertEquals(listOf("1-5", "a,b", "7"), StackedPins.entriesToShow("1-5,a\\,b,7"))
    }

    @Test
    fun stackedPinNotationLiteralBackslashPreserved() {
        assertEquals(listOf("A\\B", "C"), pins("[A\\B,C]"))
    }

    @Test
    fun stackedPinNotationEmptyIsSinglePin() {
        assertEquals(listOf(""), pins(""))
        assertTrue(StackedPins.parse("").isValid)
    }

    @Test
    fun stackedPinNotationSummarizeAgreesWithExpansion() {
        val smallest = mapOf(
            "[1,2,3]" to "1",
            "[7,3,5]" to "3",
            "[5-9]" to "5",
            "[A12,A2]" to "A2",
            "[6,7,9-11]" to "6",
            "[B\\,2,A\\,1]" to "A,1",
            "9" to "9",
            "" to "",
        )
        for ((number, first) in smallest) {
            val pins = StackedPins.parse(number)
            assertTrue(pins.isValid)
            assertEquals(first, pins.smallest)
            assertEquals(pins.count, pins.expanded().size)
        }
        for (number in listOf("[9-1]", "[1,2", "[1,5-2]", "[]")) {
            val pins = StackedPins.parse(number)
            assertFalse(pins.isValid)
            assertEquals(listOf(number) to number, pins.expanded() to pins.smallest)
        }
    }

    @Test
    fun stackedPinNotationSummarizeNeverExpandsRanges() {
        val pins = StackedPins.parse("[0-2000000000]")
        assertEquals("0" to 2_000_000_001, pins.smallest to pins.count)
    }

    @Test
    fun stackedPinNotationRejectsCountOverflow() {
        for (number in listOf("[0-2147483647]", "[0-2000000000,0-2000000000]")) {
            val pins = StackedPins.parse(number)
            assertFalse(pins.isValid)
            assertEquals(number to 1, pins.smallest to pins.count)
        }
        assertEquals(Int.MAX_VALUE, StackedPins.parse("[0-2147483646]").count)
    }

    @Test
    fun stackedPinNotationRangeEndingAtLongMax() {
        assertEquals(listOf("${Long.MAX_VALUE}"), pins("[${Long.MAX_VALUE}-${Long.MAX_VALUE}]"))
    }

    @Test
    fun stackedPinNumberLookup() {
        assertEquals(listOf("A1", "A12", "B1", "B12"), pins("[A1,A12,B1,B12]"))
        assertEquals(listOf("1", "2", "3", "4"), pins("[1-4]"))
        assertEquals(listOf("[A1"), pins("[A1"))
    }
}
