package dittotrace.schematic.editing

import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.schematic.Field
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolOrientation
import dittotrace.schematic.TextOwner
import dittotrace.schematic.body
import dittotrace.schematic.fieldExtent
import dittotrace.schematic.view.SheetView
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FieldPlacingTest {
    private val rotated by lazy { viewOf(kicadSchematic("issue16538/issue16538")) }

    private fun SheetView.box(symbol: Symbol, field: Field): Box =
        fieldExtent(field, texts.shown(TextOwner.OfSymbol(PlacedSymbol(place, symbol)), field), symbol.orientation)

    private fun Symbol.shownFields() = fields.filter { it.isVisible && it.text.isNotEmpty() }

    private fun Field.at(angle: Angle) = copy(content = content.copy(format = content.format.copy(angle = angle)))

    @Test
    fun fieldsOfTurnedSymbolsReadFromTheLeft() {
        val turned = rotated.symbols("C1").single()
        assertTrue(turned.orientation.isSideways)
        for (field in rotated.withFieldsPlaced(turned).shownFields()) {
            assertEquals(Angle.QUARTER, field.content.format.angle)
            assertTrue(rotated.box(turned, field).let { it.width > it.height })
            assertTrue(rotated.box(turned, field.at(Angle.ZERO)).let { it.width < it.height })
        }
        val upright = rotated.symbols("R1").single()
        for (field in rotated.withFieldsPlaced(upright).shownFields()) {
            assertEquals(Angle.ZERO, field.content.format.angle)
            assertTrue(rotated.box(upright, field).let { it.width > it.height })
        }
    }

    /** However the symbol lies, its fields are beside it, away from it and from each other. */
    @Test
    fun fieldsKeepClearOfTheSymbolAndEachOther() {
        val symbol = rotated.symbols("R1").single()
        for (orientation in SymbolOrientation.entries) {
            val placed = rotated.withFieldsPlaced(symbol.copy(orientation = orientation))
            val body = rotated.texts.symbols.body(PlacedSymbol(rotated.place, placed), withPins = false)
            val boxes = placed.shownFields().map { rotated.box(placed, it) }
            assertTrue(boxes.size > 1)
            boxes.forEachIndexed { i, box ->
                assertTrue(!box.intersects(body), "$orientation")
                assertTrue(boxes.drop(i + 1).none(box::intersects), "$orientation")
            }
        }
    }

    /** With the symbol turned and mirrored any way, texts begin on the side of it that they were placed on. */
    @Test
    fun fieldsBesideASymbolAreSetToIt() {
        val symbol = rotated.symbols("R1").single()
        for (orientation in SymbolOrientation.entries) {
            val placed = rotated.withFieldsPlaced(symbol.copy(orientation = orientation))
            for (field in placed.shownFields()) {
                val box = rotated.box(placed, field)
                val nearest = minOf(abs(box.left - field.at.x), abs(box.right - field.at.x), abs(box.center.x - field.at.x))
                val expected = if (field.at.x > symbol.at.x) abs(box.left - field.at.x) else abs(box.right - field.at.x)
                if (field.at.x != symbol.at.x) assertEquals(nearest, expected, "$orientation")
            }
        }
    }

    @Test
    fun unitsArePlacedByTheirOwnPins() {
        val view = viewOf(kicadSchematic("issue12814_1"))
        val units = view.symbols("U1")
        assertEquals(7, units.size)
        for (unit in units) {
            assertTrue(unit.areFieldsAutoplaced)
            val placed = view.withFieldsPlaced(unit)
            assertEquals(unit.shownFields().map { it.at }, placed.shownFields().map { it.at }, "unit ${unit.unit}")
        }
    }
}
