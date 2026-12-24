package dittotrace.schematic.files

import dittotrace.model.Uuid
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReferenceSuffixTest {
    private fun symbolsAt(schematic: Schematic, place: SheetPlace) =
        PlacedSymbols(schematic).all.filter { it.place.path == place.path && !it.baseReference.startsWith("#") }

    private fun reference(schematic: Schematic, id: Uuid, place: SheetPlace, withUnit: Boolean = true): String =
        PlacedSymbols(schematic).let { all ->
            all.reference(
                all.all.first { it.symbol.id == id && it.place.path == place.path },
                withUnit,
            )
        }

    private fun base(schematic: Schematic, id: Uuid, place: SheetPlace) =
        PlacedSymbols(schematic).all.first { it.symbol.id == id && it.place.path == place.path }.baseReference

    private fun resistors(): Triple<Schematic, List<SheetPlace>, Uuid> {
        val plain = kicadSchematic("issue13212")
        val channels = plain.showing("issue13212_subsheet_2.kicad_sch")
        assertEquals(2, channels.size)
        return Triple(
            plain.withSuffixes(channels[0] to "_M1", channels[1] to "_M2"),
            channels,
            symbolsAt(plain, channels[0]).first().symbol.id,
        )
    }

    /** A schematic whose amplifiers of two units are on two sheets that show one file. */
    private fun amplifiers(): Triple<Schematic, List<SheetPlace>, List<Uuid>> {
        val plain = kicadSchematic("legacy_hierarchy/legacy_hierarchy")
        val channels = plain.showing("ampli_ht.kicad_sch")
        val units = symbolsAt(plain, channels[0]).filter { it.baseReference == "U201" }.sortedBy(PlacedSymbol::unit)
        assertEquals(listOf(1, 2), units.map { it.unit })
        return Triple(plain.withSuffixes(channels[0] to "_V", channels[1] to "_H"), channels, units.map { it.symbol.id })
    }

    @Test
    fun saveAndLoad() {
        val (start, channels, id) = resistors()
        val schematic = start.withReference(id, channels[0], "R91").withReference(id, channels[1], "R92")
        val path = checkNotNull(channels[0].file)
        val saved = saveSchematic(schematic)
        val text = saved.getValue(path).decodeToString()
        for (reference in listOf("R91_M1", "R92_M2")) assertTrue("(reference \"$reference\")" in text, reference)

        val loaded = reload(saved, schematic, schematic.settings.copy(usesReferenceSuffixes = false)).schematic
        val first = checkNotNull(loaded.hierarchy[channels[0].path])
        assertEquals("_M1", first.referenceSuffix)
        assertEquals("R91", reference(loaded, id, first))
        val plain = saveSheet(loaded, path).decodeToString()
        assertTrue("(reference \"R91\")" in plain && "(reference \"R92\")" in plain)
        assertFalse("R91_M1" in plain)

        val suffixed = loaded.withSettings(schematic.settings)
        assertEquals("R91_M1", reference(suffixed, id, channels[0]))
        assertEquals("R91", base(suffixed, id, channels[0]))
        assertEquals("R92", base(suffixed, id, channels[1]))
    }

    @Test
    fun composesPerPath() {
        val plain = kicadSchematic("issue25112/issue25112")

        fun sheetsOf(place: SheetPlace): List<SheetPlace> = plain.hierarchy.places.filter { it.parent === place }.sortedBy { it.name }
        val outer = sheetsOf(plain.hierarchy.places.first())
        val inner = sheetsOf(outer[0])
        assertEquals(listOf(2, 2), listOf(outer.size, inner.size))

        fun Schematic.withField(place: SheetPlace, name: String, text: String) =
            changingSheet(place.sheet?.id) { sheet: Sheet -> sheet.copy(fields = sheet.fields + userField(name, text)) }
        val schematic = plain.withField(outer[0], "CH", "a").withField(outer[1], "CH", "b")
            .withSuffixes(outer[0] to "_M1", outer[1] to "_M2", inner[0] to "_\${CH}")
        val suffixes = schematic.hierarchy.places.filter { it.path.steps.size == 3 }.map { it.referenceSuffix }.toSet()
        assertEquals(setOf("_M1_a", "_M1", "_M2_b", "_M2"), suffixes)

        val odd = schematic.withSettings(schematic.settings.copy(variables = mapOf("LOT" to "7")))
            .withSuffixes(outer[1] to "_\${CH}\${LOT}\${REVISION}\${Sheetfile}")
        assertEquals("_b\${LOT}\${REVISION}\${Sheetfile}", odd.hierarchy[outer[1].path]?.referenceSuffix)
    }

    @Test
    fun channelRefsCompose() {
        val (schematic, channels, id) = resistors()
        for ((channel, suffix) in channels.zip(listOf("_M1", "_M2"))) {
            assertEquals(base(schematic, id, channel) + suffix, reference(schematic, id, channel))
        }
    }

    @Test
    fun loadStripsDowngradedPackageSuffix() {
        val (start, channels, units) = amplifiers()
        val (a, b) = units
        val plain = start.withSettings(start.settings.copy(usesReferenceSuffixes = false))

        fun Schematic.loaded() = reload(saveSchematic(this), this).schematic
        val shared = plain.withReference(a, channels[1], "U9_H").withReference(b, channels[0], "U9_H")
            .withReference(a, channels[0], "U8_H").withReference(b, channels[1], "U8_H").loaded()
        assertEquals("U9", base(shared, b, channels[0]))
        assertEquals("U8", base(shared, a, channels[0]))

        val longer = plain.withSuffixes(channels[1] to "_H2_V").let { it.withSettings(plain.settings) }
        val odd = longer.withReference(a, channels[1], "U9_H2_V").withReference(b, channels[0], "U9_H2_V").loaded()
        assertEquals("U9", base(odd, b, channels[0]))
    }

    @Test
    fun outputsAgreeOnComposedRefs() {
        val (start, channels, units) = amplifiers()
        val (a, b) = units
        val schematic = start.withReference(a, channels[0], "U8").withReference(b, channels[1], "U8")
            .withReference(a, channels[1], "U9").withReference(b, channels[0], "U9")
        assertEquals("U9_H", reference(schematic, b, channels[0], withUnit = false))
        assertEquals("U9B_V", reference(schematic, b, channels[0]))
        assertEquals("U8_H", reference(schematic, a, channels[0], withUnit = false))
        val again = reload(saveSchematic(schematic), schematic).schematic
        assertEquals("U9_H", reference(again, b, channels[0], withUnit = false))
    }
}
