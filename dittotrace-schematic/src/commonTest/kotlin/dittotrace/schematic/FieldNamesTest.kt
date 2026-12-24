package dittotrace.schematic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FieldNamesTest {
    private val ofSymbols = FieldKind.entries.filter { it <= FieldKind.DESCRIPTION }.toSet()

    @Test
    fun fixedNamesAreTheSameInCapitals() {
        for (name in ofSymbols.mapNotNull { it.fixedName }) assertTrue(areSameField(name, name.uppercase(), ofSymbols))
        val ofSheets = setOf(FieldKind.SHEET_NAME, FieldKind.SHEET_FILE)
        assertTrue(areSameField("Sheetname", "SHEETNAME", ofSheets))
        assertFalse(areSameField("Value", "VALUE", ofSheets))
        assertTrue(areSameField("Intersheetrefs", "INTERSHEETREFS", setOf(FieldKind.INTERSHEET_REFERENCES)))
        assertFalse(areSameField("Value", "VALUE", emptySet()))
    }

    @Test
    fun otherNamesAreTheSameOnlyIfTheyAreEqual() {
        val pairs = listOf(
            "Manufacturer" to "MANUFACTURER",
            "MPN" to "mpn",
            "MPN" to "Description",
            "Value" to "MyValue",
            "Same" to "Same",
            "" to "",
        )
        assertEquals(listOf(false, false, false, false, true, true), pairs.map { (a, b) -> areSameField(a, b, ofSymbols) })
    }
}
