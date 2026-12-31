package dittotrace.board

import kotlin.test.Test
import kotlin.test.assertEquals

class ZoneNamesTest {
    @Test
    fun aNameThatIsTakenGetsTheNextFreeNumber() {
        val taken = mutableSetOf("A", "A_1")
        assertEquals("A_2", uniqueZoneName("A", taken::contains).also(taken::add))
        assertEquals("A_3", uniqueZoneName("A_1", taken::contains))
        assertEquals("GND_POUR_1", uniqueZoneName("GND_POUR", setOf("GND_POUR")::contains))
        assertEquals("B_1", uniqueZoneName("B_1", taken::contains))
        assertEquals("", uniqueZoneName("") { true })
    }
}
