package dittotrace.simulation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuantityTest {
    @Test
    fun writesSpiceNotation() {
        val cases =
            mapOf(
                "1M" to "1Meg", "1m" to "1m", "4.7k" to "4.7k", "1000" to "1000", "3,3u" to "3.3u", "1a" to "1e-18",
                "2P" to "2e+15", "1500k" to "1500k", "1e3" to "1k", "1e4k" to "10Meg", "-" to "0", "-5.25n" to "-5.25n",
                "+7" to "7", "5." to "5.", ".5p" to "0.5p", "" to "", "k" to "k", "1e" to "1e", "1x" to "1x",
                "{gain}" to "{gain}", "123456789012345678901u" to "123456789012345678901u",
            )
        for ((text, expected) in cases) assertEquals(expected, spiceQuantity(text), text)
    }

    @Test
    fun readsSpiceNotation() {
        val cases = mapOf("1Meg" to "1M", "1M" to "1m", "1MEGohm" to "1M", "10pF" to "10p", "1f" to "1000a", "2.5V" to "2.5", "T" to "T")
        for ((text, expected) in cases) assertEquals(expected, convertNotation(text, Notation.SPICE, Notation.SI), text)
    }

    @Test
    fun readsValues() {
        assertEquals(4700.0, quantityValue("4.7k"))
        assertEquals(1e-6, quantityValue("1u"))
        assertNull(quantityValue("4k7"))
        assertEquals(3000, wholeQuantity("3k"))
        assertEquals(3, wholeQuantity("3.0"))
        assertNull(wholeQuantity("3.5"))
        assertNull(wholeQuantity("3m"))
    }

    @Test
    fun tellsNumbersFromText() {
        assertTrue(isQuantity("4.7k"))
        assertTrue(isQuantity(""))
        assertFalse(isQuantity("4k7"))
        assertFalse(isQuantity("4.7k", isWhole = true))
        assertTrue(isQuantity("4Meg", isWhole = true, Notation.SPICE))
    }

    @Test
    fun picksPrefixForValue() {
        val cases = mapOf(4700.0 to "4.7k", 0.0 to "0", 1e-6 to "1u", -2.2e-9 to "-2.2n", 1.5 to "1.5", 1e30 to "1e+30")
        for ((value, expected) in cases) assertEquals(expected, normalizedQuantity(value))
    }
}
