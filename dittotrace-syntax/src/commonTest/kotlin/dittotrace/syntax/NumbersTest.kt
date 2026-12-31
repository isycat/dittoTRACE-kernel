package dittotrace.syntax

import kotlin.math.pow
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val BOARD_PLACES = 6
private const val SCHEMATIC_PLACES = 4

private fun units(text: String, places: Int, limit: Int = Int.MAX_VALUE) =
    SyntaxReader(text.encodeToByteArray(), Keywords()).apply { next() }.units(places, limit)

class NumbersTest {
    @Test
    fun vector2IUnitFormat() {
        fun pair(x: Int, y: Int, places: Int) = "${formatUnits(x, places)} ${formatUnits(y, places)}"
        val cases = listOf(
            Triple(123456, 52525252, "12.3456 5252.5252" to "0.123456 52.525252"),
            Triple(0, 0, "0 0" to "0 0"),
            Triple(-123456, -52525252, "-12.3456 -5252.5252" to "-0.123456 -52.525252"),
            Triple(-350000, 0, "-35 0" to "-0.35 0"),
            Triple(Int.MIN_VALUE, Int.MAX_VALUE, "-214748.3648 214748.3647" to "-2147.483648 2147.483647"),
            Triple(1, -100, "0.0001 -0.01" to "0.000001 -0.0001"),
        )
        for ((x, y, text) in cases) assertEquals(text, pair(x, y, SCHEMATIC_PLACES) to pair(x, y, BOARD_PLACES))
    }

    @Test
    fun lengthsComeBackFromTheirText() {
        val random = Random(1)
        val values = List(2000) { random.nextInt() shr random.nextInt(31) } + listOf(Int.MIN_VALUE + 1, Int.MAX_VALUE)
        for (value in values) assertEquals(value, units(formatUnits(value, BOARD_PLACES), BOARD_PLACES))
    }

    @Test
    fun lengthsWithMorePlacesRoundAndLongOnesStop() {
        assertEquals(1_234_568, units("1.2345678", BOARD_PLACES))
        assertEquals(-1, units("-0.0000005", BOARD_PLACES))
        assertEquals(25_400, units("2.54e-2", BOARD_PLACES))
        assertEquals(Int.MAX_VALUE - 10, units("99999999999999999999", BOARD_PLACES, Int.MAX_VALUE - 10))
        assertEquals(10 - Int.MAX_VALUE, units("-2147.5", BOARD_PLACES, Int.MAX_VALUE - 10))
    }

    @Test
    fun numbersAreReadToTheNearestDouble() {
        val cases = listOf(
            "0" to 0.0, "1.5" to 1.5, "3.14" to 3.14, "1e22" to 1e22, "1e23" to 1e23,
            "123456789012345678901234567890" to 1.2345678901234568e29,
            "2.2250738585072011e-308" to 2.225073858507201e-308, "4.9e-324" to 4.9e-324, "2e-324" to 0.0,
            "1.7976931348623157e308" to Double.MAX_VALUE,
            "1e400" to Double.POSITIVE_INFINITY, "9007199254740993" to 9007199254740992.0,
            "9007199254740993.00000000000000000001" to 9007199254740994.0,
            "0.000000000000000000000000000000012345678901234567890" to 1.2345678901234568e-32, "-7.5mm" to -7.5,
        )
        for ((text, value) in cases) assertEquals(value.toRawBits(), parseDouble(text)?.toRawBits(), text)
        assertNull(parseDouble("mm"))
        assertNull(parseDouble("-"))
    }

    @Test
    fun double2StrNearMaxParsesBack() {
        for (value in listOf(1.7976931345e308, Double.MAX_VALUE, -Double.MAX_VALUE)) {
            assertEquals(value, parseDouble(formatNumber(value)))
        }
        assertEquals("1.7976931348623157e+308", formatNumber(Double.MAX_VALUE))
    }

    @Test
    fun plainNumbersKeepTenDigits() {
        val cases = listOf(
            0.0 to "0", 1.0 to "1", -90.0 to "-90", 0.1 to "0.1", 1.0 / 3 to "0.3333333333", 2.0 / 3 to "0.6666666667",
            100.0 / 3 to "33.33333333",
            9999999999.5 to "1e+10", 12345678901.0 to "1.23456789e+10", 9999999999.0 to "9999999999", 0.00025 to "0.00025",
            0.0001 to "0.0001",
            0.00005 to "0.00005", 1.23e-10 to "0.000000000123", 1e-17 to "0", 1e100 to "1e+100", 0.99999999999 to "1",
            1234567.8901 to "1234567.89",
        )
        for ((value, text) in cases) assertEquals(text, formatNumber(value), "$value")
        assertEquals("5e-05", formatTenDigits(0.00005))
        assertEquals("-0", formatTenDigits(-0.0))
        assertEquals("0.0009765625", formatTenDigits(2.0.pow(-10)))
    }

    @Test
    fun tiesRoundToAnEvenDigit() {
        assertEquals("1000000000", formatTenDigits(1000000000.5))
        assertEquals("1000000002", formatTenDigits(1000000001.5))
        assertEquals("0.1220703125", formatTenDigits(0.1220703125))
    }

    @Test
    fun exactNumbersHaveTheFewestDigits() {
        fun text(value: Double) = ByteSink().apply { exact(value) }.toString()
        val cases = mapOf(
            0.1 to "0.1", 45.0 to "45", -0.0 to "-0", 1.0 / 3 to "0.3333333333333333", 0.1 + 0.2 to "0.30000000000000004",
            1e-7 to "0.0000001",
            1e20 to "100000000000000000000", -22.5 to "-22.5", 123456789.123 to "123456789.123",
        )
        for ((value, expected) in cases) assertEquals(expected, text(value))
        val random = Random(9)
        repeat(20_000) {
            val value = Double.fromBits(random.nextLong())
            val near = random.nextDouble(-400.0, 400.0)
            if (value.isFinite()) assertEquals(value.toRawBits(), parseDouble(text(value))?.toRawBits())
            assertEquals(near.toRawBits(), parseDouble(text(near))?.toRawBits())
        }
    }
}
