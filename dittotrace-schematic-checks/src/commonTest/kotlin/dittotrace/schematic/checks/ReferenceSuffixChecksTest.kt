package dittotrace.schematic.checks

import dittotrace.model.Uuid
import dittotrace.schematic.FieldKind
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.files.TopSheetFile
import dittotrace.schematic.files.loadSchematic
import dittotrace.schematic.files.saveSchematic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class ReferenceSuffixChecksTest {
    private fun Checked.useSuffixes(uses: Boolean) {
        schematic = schematic.withSettings(schematic.settings.copy(usesReferenceSuffixes = uses))
    }

    private fun Checked.setSuffix(place: SheetPlace, suffix: String) = edit(checkNotNull(place.parent), checkNotNull(place.sheet).id) {
        val sheet = it as Sheet
        val others = sheet.fields.filter { field -> field.kind != FieldKind.REFERENCE_SUFFIX }
        sheet.copy(fields = others + field("Reference Suffix", suffix).copy(kind = FieldKind.REFERENCE_SUFFIX))
    }

    @Test
    fun ercChecks() {
        val project = kicadProject("issue13212")
        project.useSuffixes(true)
        assertEquals(1, project.find(Check.DUPLICATE_SHEET_SUFFIX).size)
        val channels = project.places("issue13212_subsheet_2.kicad_sch")
        project.setSuffix(channels[0], "_M1")
        project.setSuffix(channels[1], "_M2")
        assertEquals(1, project.find(Check.REFERENCE_SUFFIX_MISMATCH).size)

        project.useSuffixes(false)
        project.setSuffix(channels[1], "_M1")
        assertEquals(0, project.find(Check.DUPLICATE_SHEET_SUFFIX).size)
        project.setSuffix(channels[1], "_M2")
        val saved = saveSchematic(project.schematic)
        val tops = project.schematic.tops.map { TopSheetFile(it.file, it.id, it.name) }

        fun reloaded(uses: Boolean) = Checked(
            assertNotNull(loadSchematic(tops, project.schematic.settings.copy(usesReferenceSuffixes = uses), saved::get)).schematic,
        )
        assertEquals(0, reloaded(false).find(Check.REFERENCE_SUFFIX_MISMATCH).size)
        val loaded = reloaded(true)
        assertEquals(2, loaded.find(Check.REFERENCE_SUFFIX_MISMATCH).size)
        val place = assertNotNull(loaded.schematic.hierarchy[channels[0].path])
        val symbol = loaded.items<Symbol>(place).first()
        loaded.edit(place, symbol.id) {
            val own = (it as Symbol).numbered(place.path, "R99")
            own.copy(instances = own.instances.map { one -> if (one.path == place.path) one.copy(lacksSuffix = false) else one })
        }
        assertEquals(1, loaded.find(Check.REFERENCE_SUFFIX_MISMATCH).size)
    }

    @Test
    fun ercChecksComposedPackageValues() {
        val project = kicadProject("legacy_hierarchy/legacy_hierarchy")
        val channels = project.places("ampli_ht.kicad_sch")
        val root = project.schematic.hierarchy.places.first()
        val source = PlacedSymbols(project.schematic).all
            .first { it.place.path == channels[0].path && it.baseReference == "U201" && it.unit == 1 }.symbol
        val first = source.copy(id = Uuid.random(), instances = emptyList()).numbered(channels[0].path, "U777", 1)
            .numbered(channels[1].path, "U778", 1).withText(FieldKind.VALUE, "first-value")
        val second = source.copy(id = Uuid.random(), instances = emptyList()).numbered(root.path, "U777_V2", 2)
            .withText(FieldKind.VALUE, "second-value")
        project.add(channels[0], first)
        project.add(root, second)
        project.set(root) { file ->
            val drawn = project.file(channels[0]).symbols.getValue(source.libraryName)
            file.copy(symbols = file.symbols + (source.libraryName to drawn))
        }
        project.setSuffix(channels[0], "_V2")
        project.setSuffix(channels[1], "_H")
        project.useSuffixes(true)
        assertEquals(1, project.find(Check.UNIT_VALUES_DIFFER).size)
        project.edit(root, second.id) { (it as Symbol).withText(FieldKind.VALUE, "first-value") }
        assertEquals(0, project.find(Check.UNIT_VALUES_DIFFER).size)
    }
}
