package dittotrace.schematic

import dittotrace.model.LibraryId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PinMapsTest {
    private val small = LibraryId("Package_DFN", "DFN-8")
    private val symbol = LibrarySymbol(
        LibraryId("", "part"),
        footprints = listOf(AssociatedFootprint(small, "DFN-8-EP")),
        pinMaps = listOf(PinMap("DFN-8-EP", mapOf("4" to "[4,9]")), PinMap("SWAP", mapOf("1" to "8"))),
    )

    private fun pad(number: String, choice: PinMapChoice = PinMapChoice.DEFAULT, footprint: LibraryId? = small) =
        choice.padOf(number, symbol.pinMap(choice, footprint))

    @Test
    fun footprintSaysWhichMapIsUsed() {
        assertEquals("[4,9]", pad("4"))
        assertNull(pad("8"))
        assertNull(pad("4", footprint = LibraryId("", "other")))
    }

    @Test
    fun symbolOnTheSheetCanChooseItsMap() {
        val named = PinMapChoice(PinMapChoice.Mode.NAMED_MAP, "SWAP")
        assertEquals("8", pad("1", named))
        assertEquals("[4,9]", pad("4", named.copy(map = "gone")))
        assertEquals("99", pad("4", PinMapChoice(edits = mapOf("4" to "99"))))
        val own = PinMapChoice(PinMapChoice.Mode.IDENTITY)
        assertNull(pad("4", own))
        assertNull(pad("4", own.copy(edits = mapOf("4" to "99"))))
    }
}
