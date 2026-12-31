package dittotrace.drawing

import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals

class StrokeFontTest {
    @Test
    fun tabCheck() {
        val cases = listOf(
            "v34_STM23G491\t\tController STM32\t(column 3)" to "v34_LPC1758\t\t\tController NXP\t\t(column 3)",
            "1\td9c1892a\t\t\tMOLEX\t\t\t1053071202\t\t\t\t\t12\t\tCONNECTOR" to
                "REF\tPART NUMBER\t\t\tMANUFACTURER\tMANUFACTURER PART NUMBER\tQTY\t\tCONNECTOR",
            "5\tC-000208\t\t\tMCMASTER/CARR\t8054T13 BLUE\t\t\t\t3960MM\tCONNECTOR" to
                "REF\tPART NUMBER\t\t\tMANUFACTURER\tMANUFACTURER PART NUMBER\tQTY\t\tCONNECTOR",
            "0\t\t\t\tlinvA\t\t\tL" to "3\t\t\t\tlloadA\t\t\tL",
            "6\t\t\t\tVpccA\t\t\tL" to "14\t\t\t\t--\t\t\t\tL",
        )
        for ((first, second) in cases) assertEquals(width(first, 1000), width(second, 1000), first)
    }

    @Test
    fun zeroSizeTab() = assertEquals(0, width("A\tB", 0))

    @Test
    fun charactersWithoutAGlyphAreQuestionMarks() {
        assertEquals(width("??", 1000), width("\uD83D\uDE00\u0001", 1000))
    }

    private fun width(text: String, size: Int): Int =
        StrokeFont.layOut(text, 0, text.length, Point.ZERO, Point(size, size), RunStyle.PLAIN).x
}
