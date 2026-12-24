package dittotrace.schematic.editing

import dittotrace.model.Uuid
import dittotrace.schematic.FieldKind
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.faultInField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SuffixNumberingTest {
    private val file = "issue13212_subsheet_2.kicad_sch"

    private fun resistors(first: String = "_M1", second: String = "_M2"): Pair<Edited, List<SheetPlace>> {
        val edited = Edited("issue13212")
        val channels = edited.showing(file)
        edited.setSuffixes(channels[0] to first, channels[1] to second)
        return edited to edited.showing(file)
    }

    private fun Edited.firstAt(place: SheetPlace) = placed.first { it.place.path == place.path }.symbol.id

    private fun Edited.numberAt(place: SheetPlace, vararg ids: Uuid) = number(ids.map { at(place, it) })

    @Test
    fun suffixTextRules() {
        assertNull(faultInField(FieldKind.REFERENCE_SUFFIX, "_\${CH}"))
        for (bad in listOf("_M 1", "_M?", "_M1,_M2", "2", "{brace}comma}", "a\tb")) {
            assertNotNull(faultInField(FieldKind.REFERENCE_SUFFIX, bad), bad)
        }
        for (bad in listOf("", "1", "R 1", "\${A}")) assertNotNull(faultInField(FieldKind.REFERENCE, bad), bad)
        for (kind in listOf(FieldKind.SHEET_NAME, FieldKind.SHEET_FILE)) assertNotNull(faultInField(kind, ""))
        assertNotNull(faultInField(FieldKind.SHEET_NAME, "a/b"))
        assertNull(faultInField(FieldKind.VALUE, ""))

        val inUse = setOf(
            "_M1", "_M3", "_M09", "_K01", "_A", "_AY", "_b", "_z", "_LEFT", "_N2X", "_1ZZ", "_1AAA", "_W0", "_W18446744073709551615",
        )
        assertEquals("_M10", nextSuffix("_M1", inUse))
        assertEquals("_AZ", nextSuffix("_A", inUse))
        assertEquals("_LEFT", nextSuffix("_LEFT", inUse))
        assertEquals("_K02", nextSuffix("_K01", inUse))
        assertEquals("_aa", nextSuffix("_b", inUse))
        assertEquals("_M11", nextSuffix("_M1", inUse) { it == "_M10" })
    }

    @Test
    fun suffixModeSharesOneBase() {
        val (edited, channels) = resistors()
        val id = edited.firstAt(channels[0])
        edited.number(old = OldNumbers.REPLACE)
        assertEquals(edited.base(channels[0], id) + "_M2", edited.reference(channels[1], id))
        assertEquals((1..7).mapTo(HashSet()) { "R$it" }, edited.placed.mapTo(HashSet()) { it.baseReference })

        for (channel in channels) edited.setBase(channel, id, "R?")
        edited.numberNew(channels[0], id)
        assertEquals("R7", edited.base(channels[0], id))
        assertEquals("R7", edited.base(channels[1], id))
    }

    @Test
    fun separateNumberingIgnoresConfiguredSuffixes() {
        val (edited, channels) = resistors()
        val id = edited.firstAt(channels[0])
        edited.useSuffixes(false)
        assertEquals("_M1", edited.showing(file)[0].referenceSuffix)
        assertEquals(edited.base(channels[0], id), edited.reference(channels[0], id))
        edited.setBase(channels[0], id, "R?")
        edited.number(listOf(edited.at(channels[0], id)), OldNumbers.REPLACE)
        val base = edited.base(channels[0], id)
        assertNotEquals("R?", base)
        assertEquals(base, edited.reference(channels[0], id))
        edited.useSuffixes(true)
        assertEquals(base + "_M1", edited.reference(channels[0], id))
    }

    @Test
    fun separateNumberingResetUsesDistinctPlainReferences() {
        val (edited, channels) = resistors()
        val id = edited.firstAt(channels[0])
        edited.setBase(edited.root, edited.at(edited.root, "R1"), "R1_M2")
        edited.useSuffixes(false)
        edited.number(old = OldNumbers.REPLACE)
        assertEquals(0, edited.duplicates())
        assertNotEquals(edited.reference(channels[0], id), edited.reference(channels[1], id))
        for (channel in channels) assertEquals(edited.base(channel, id), edited.reference(channel, id))
    }

    @Test
    fun suffixModeNewReferenceAvoidsComposedCollision() {
        val (edited, channels) = resistors()
        val id = edited.firstAt(channels[0])
        val other = edited.at(edited.root, "R1")
        edited.setBase(edited.root, other, "R1_M2")
        for (channel in channels) edited.setBase(channel, id, "R?")
        edited.numberAt(channels[0], id)
        assertEquals("R1_M2", edited.reference(edited.root, other))
        assertEquals(listOf("R7_M1", "R7_M2"), channels.map { edited.reference(it, id) })
    }

    @Test
    fun suffixModeRenumbersComposedCollision() {
        val (edited, channels) = resistors("_A", "2")
        val single = edited.showing("issue13212_subsheet_1.kicad_sch").first()
        val id = edited.firstAt(channels[0])
        val other = edited.firstAt(single)
        edited.setBase(channels[0], id, "R91")
        edited.setBase(channels[1], id, "R92")
        edited.setBase(single, other, "R912")
        edited.numberAt(channels[0], id)
        assertNotEquals(edited.reference(channels[1], id), edited.reference(single, other))

        edited.setSuffixes(channels[1] to "A1")
        edited.setBase(channels[0], id, "R91")
        edited.setBase(channels[1], id, "R91")
        edited.setBase(single, other, "R91A1")
        assertEquals(1, edited.duplicates())
        edited.setBase(channels[1], id, "R92")
        edited.number()
        assertNotEquals(edited.reference(channels[1], id), edited.reference(single, other))
    }

    @Test
    fun suffixModeAnnotatesPackages() {
        val edited = Edited("legacy_hierarchy/legacy_hierarchy")
        edited.showing("ampli_ht.kicad_sch").let { (first, second) -> edited.setSuffixes(first to "_V", second to "_H") }
        val channels = edited.showing("ampli_ht.kicad_sch")
        val x = edited.at(channels[0], "R203_V")
        val y = edited.at(channels[0], "R213_V")
        val units = listOf(1, 2).map { edited.at(channels[0], "U201_V", it) }
        edited.setBase(channels[1], x, "R213")
        edited.setBase(channels[1], y, "R203")
        edited.numberAt(channels[1], x)
        assertEquals(edited.base(channels[0], x), edited.base(channels[1], x))
        assertNotEquals(edited.reference(channels[1], y), edited.reference(channels[1], x))

        edited.setBase(channels[1], x, "U201")
        edited.numberAt(channels[0], *units.toTypedArray())
        assertEquals(edited.base(channels[0], units[0]), edited.base(channels[0], units[1]))
        assertNotEquals("U201", edited.base(channels[0], units[0]))

        for (channel in channels) {
            edited.setBase(channel, units[0], "U1")
            edited.setBase(channel, units[1], "U?")
        }
        edited.numberNew(channels[0], units[1])
        for (channel in channels) assertEquals("U1", edited.base(channel, units[1]))

        edited.setUnit(channels[1], units[0], 2)
        edited.setUnit(channels[1], units[1], 1)
        edited.schematic = edited.schematic.withoutNumbers(edited.placed.filter { it.symbol.id in units }).schematic
        edited.number()
        val parts = edited.placed.filter {
            it.symbol.id in units
        }.groupBy(edited::reference).mapValues { (_, it) -> it.map { it.unit }.sorted() }
        assertEquals(2, parts.size)
        for ((name, found) in parts) {
            assertEquals(listOf(1, 2), found, name)
            assertEquals(false, '?' in name, name)
        }
    }

    @Test
    fun sheetsWithOneSuffixCannotBeNumbered() {
        val (edited, _) = resistors("_M1", "_M1")
        assertIs<NumberingResult.SameSuffix>(edited.schematic.withNumbers())
    }

    @Test
    fun userTextMapsToBase() {
        val (edited, channels) = resistors()
        val id = edited.firstAt(channels[0])

        fun resolve(vararg references: String) = PlacedSymbols(edited.schematic)
            .baseReferences(channels.zip(references) { place, text -> BoardReference(edited.at(place, id), text) })
        assertEquals(List(2) { BoardReferenceResult.Accepted("R7") }, resolve("R7_M1", "R7_M2"))
        assertEquals(List(2) { BoardReferenceResult.NotForAll }, resolve("R7_M1", "R1_M2"))
        assertEquals(listOf(BoardReferenceResult.LacksSuffix("_M1"), BoardReferenceResult.NotForAll), resolve("R7", "R7_M2"))

        fun typed(place: SheetPlace, text: String) = PlacedSymbols(edited.schematic).baseReference(edited.at(place, id), text)
        assertEquals(BaseReference.Found("R77"), typed(channels[1], "R77_M2"))
        edited.schematic = edited.schematic.withReference(edited.at(channels[1], id), "R77").schematic
        assertEquals("R77_M1", edited.reference(channels[0], id))

        edited.setSuffixes(channels[0] to "_A", channels[1] to "_B_A")
        assertIs<BaseReference.OfOtherSheet>(typed(channels[0], "R8_B_A"))
        edited.setBase(channels[0], id, "R8_B")
        assertEquals(BaseReference.Found("R8_B"), typed(channels[0], "R8_B_A"))

        edited.useSuffixes(false)
        assertEquals(BaseReference.Found("R5_M2"), typed(channels[1], "R5_M2"))
    }
}
