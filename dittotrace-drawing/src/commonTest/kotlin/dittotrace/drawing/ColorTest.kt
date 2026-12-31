package dittotrace.drawing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ColorTest {
    @Test
    fun basicOps() {
        val color = Color(0.4, 0.5, 0.6, 0.7)
        assertEquals(color, color.copy())
        assertNotEquals(color, Color(0.1, 0.2, 0.3, 0.4))
    }

    @Test
    fun compare() {
        val a = Color(0.5, 0.5, 0.5, 0.5)
        assertEquals(0, a.compareTo(a.copy()))
        assertEquals(a.hashCode(), a.copy().hashCode())
        val changes = listOf<(Double) -> Color>(
            { a.copy(red = it) },
            { a.copy(green = it) },
            { a.copy(blue = it) },
            { a.copy(alpha = it) },
        )
        for (change in changes) {
            assertTrue(a > change(0.25))
            assertTrue(a < change(0.75))
        }
    }

    @Test
    fun textForms() {
        assertEquals(Color.ofBytes(255, 128, 0), Color.parse(" #FF8000 "))
        assertEquals("#FF800040", checkNotNull(Color.parse("#ff800040")).toHex())
        assertEquals(Color.ofBytes(1, 2, 3, 0.5), Color.parse("rgba(1, 2, 3, 0.5)"))
        assertEquals(Color.ofBytes(1, 2, 3), Color.parse("rgb(1,2,3)"))
        for (wrong in listOf("", "#12345", "red", "rgb(1,2)", "#GG0000")) assertNull(Color.parse(wrong), wrong)
    }
}
