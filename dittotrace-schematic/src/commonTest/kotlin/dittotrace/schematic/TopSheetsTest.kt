package dittotrace.schematic

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import kotlin.test.Test
import kotlin.test.assertEquals

/** Schematics with more than one sheet at the top. */
class TopSheetsTest {
    private fun sheet(name: String) = Sheet(
        Uuid.random(),
        Point.ZERO,
        Point(100000, 100000),
        listOf(FieldKind.SHEET_NAME to name, FieldKind.SHEET_FILE to "$name.kicad_sch").map { (kind, text) ->
            Field(kind, checkNotNull(kind.fixedName), StyledText(text, TextFormat(Point(12700, 12700))))
        },
    )

    private fun file(vararg sheets: Sheet) = SheetFile(Uuid.random(), items = Table.of(sheets.asList()))

    private fun top(name: String, page: String = "") = TopSheet(Uuid.random(), "$name.kicad_sch", name, page)

    private fun Schematic.names() = hierarchy.places.map { it.name }

    private val base = top("Base", "1")
    private val copy = top("Copy", "2")
    private val files = mapOf(base.file to file(), copy.file to file())

    @Test
    fun hierarchyUpdatesOnSheetOperations() {
        val one = Schematic(files, listOf(base))
        assertEquals(listOf("Base"), one.names())
        val two = one.withTops(one.tops + copy)
        assertEquals(listOf("Base", "Copy"), two.names())
        assertEquals(listOf("Base"), one.names())
        assertEquals(listOf(copy, base), two.withTops(listOf(copy, base)).tops)
        assertEquals(listOf("Copy"), two.withTops(two.tops - base).names())
    }

    @Test
    fun everyTopSheetHasItsSheets() {
        val first = sheet("First")
        val second = sheet("Second")
        val all = mapOf(
            base.file to file(first),
            copy.file to file(second, first),
            "First.kicad_sch" to file(),
            "Second.kicad_sch" to file(),
        )
        val places = Schematic(all, listOf(base, copy)).hierarchy.places
        assertEquals(5, places.size)
        assertEquals(
            setOf("Base" to "First", "Copy" to "First", "Copy" to "Second"),
            places.mapNotNull { place ->
                place.parent?.let { it.name to place.name }
            }.toSet(),
        )
        assertEquals(listOf(base, copy), places.filter { it.parent == null }.map { it.top })
    }

    @Test
    fun filesOfOtherSchematicsAreKnown() {
        val shown = sheet("First")
        val schematic = Schematic(mapOf(base.file to file(shown), "First.kicad_sch" to file()), listOf(base))
        assertEquals(emptySet(), schematic.filesOfOthers())
        val elsewhere = shown.copy(instances = listOf(SheetInstance(UuidPath(listOf(Uuid.random())), "3")))
        assertEquals(setOf(base.file), schematic.withFile(base.file, file(elsewhere)).filesOfOthers())
    }
}
