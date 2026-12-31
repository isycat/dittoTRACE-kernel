package dittotrace.simulation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DecompositionTest {
    @Test
    fun readsSharedPins() {
        val found = Decomposition.parse("mode=repeat shared=VCC,VEE")
        assertTrue(found.isRepeated)
        assertEquals(listOf("VCC", "VEE"), found.sharedPins)
    }

    @Test
    fun writesSharedPins() = assertEquals("mode=repeat shared=VCC,VEE", Decomposition(true, listOf("VCC", "VEE")).toString())

    @Test
    fun writesWhatItReads() = assertEquals("mode=repeat shared=VCC,VEE", Decomposition.parse("mode=repeat shared=VCC,VEE").toString())

    @Test
    fun repeatsWithoutSharedPins() {
        val found = Decomposition.parse("mode=repeat")
        assertTrue(found.isRepeated)
        assertTrue(found.sharedPins.isEmpty())
        assertEquals("mode=repeat", found.toString())
    }

    @Test
    fun takesNoTextForOneDevice() = checkOneDevice("")

    @Test
    fun takesUnknownModeForOneDevice() = checkOneDevice("mode=bogus shared=VCC")

    @Test
    fun writesNothingForOneDevice() = checkOneDevice("mode=whole")

    private fun checkOneDevice(text: String) {
        val found = Decomposition.parse(text)
        assertFalse(found.isRepeated)
        assertEquals("", found.toString())
    }
}
