package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.LabelShape
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.PinDirection
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedPin
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.SheetSide
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.TopSheet
import dittotrace.schematic.pinsOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

private const val PATH = "a.kicad_sch"

/** Pins, the labels at them and sheet pins that change places or are made, and items that are repeated. */
class PinSwappingTest {
    private val top = Uuid.random()

    /** Three units of two pins each. */
    private val library = library("X").copy(
        unitCount = 3,
        items = (1..3).flatMap { unit ->
            listOf(
                LibraryPin("${2 * unit - 1}", "A", PinType.PASSIVE, at = Point(0, 0), direction = PinDirection.RIGHT, unit = unit),
                LibraryPin(
                    "${2 * unit}",
                    "B",
                    PinType.PASSIVE,
                    at = Point(1000, 0),
                    direction = PinDirection.LEFT,
                    length = 7,
                    unit = unit,
                ),
            )
        },
    )

    private fun unit(number: Int, reference: String = "U1") = Symbol(
        Uuid.random(),
        library.id,
        at = Point(0, 10_000 * number),
        unit = number,
        fields = listOf(Field(FieldKind.REFERENCE, "Reference", styled(reference))),
        pins = listOf(PlacedPin("${2 * number - 1}", Uuid.random()), PlacedPin("${2 * number}", Uuid.random())),
        instances = listOf(SymbolInstance(UuidPath(listOf(top)), reference, number)),
    )

    private fun schematicOf(vararg items: SchematicItem, files: Map<String, SheetFile> = emptyMap()) = Schematic(
        files + (PATH to SheetFile(Uuid.random(), items = Table.of(items.asList()), symbols = mapOf("${library.id}" to library))),
        listOf(TopSheet(top, PATH)),
    )

    private val Schematic.sheet get() = files.getValue(PATH)

    private fun Schematic.after(command: Command<Schematic>): Schematic = assertIs<Outcome.Done<Schematic>>(command.applyTo(this)).design

    private fun refused(schematic: Schematic, command: Command<Schematic>) = assertIs<Outcome.Refused>(command.applyTo(schematic))

    private val Schematic.labels get() = sheet.items.items.filterIsInstance<Label>().sortedBy { it.at.y * 10L + it.at.x }.map { it.text }

    @Test
    fun pinsTakeEachOthersPlaces() {
        val before = schematicOf(unit(1), unit(2))
        val item = before.sheet.items.handles[0]
        val after = before.after(SwapPins(PATH, item, listOf("1", "2"), Uuid.NIL))
        val symbol = after.sheet.items[item] as Symbol
        assertEquals(
            mapOf(
                "1" to Triple(Point(1000, 0), PinDirection.LEFT, 7),
                "2" to Triple(Point(0, 0), PinDirection.RIGHT, library.pins[0].length),
            ),
            after.sheet.pinsOf(symbol).associate { it.number to Triple(it.at, it.direction, it.length) },
        )
        assertEquals(before.sheet.pinsOf(unit(2)), after.sheet.pinsOf(after.sheet.items.items[1] as Symbol))
        assertEquals(setOf("X", "X_1"), after.sheet.symbols.keys)
        refused(before, SwapPins(PATH, item, listOf("1", "9"), Uuid.NIL))
        refused(before, SwapPins(PATH, item, listOf("1", "1"), Uuid.NIL))
        val elsewhere = unit(1).let {
            it.copy(
                instances =
                it.instances + SymbolInstance(UuidPath(listOf(Uuid.random())), "U1", project = "other"),
            )
        }
        refused(schematicOf(elsewhere), SwapPins(PATH, 0, listOf("1", "2"), Uuid.NIL))
    }

    @Test
    fun labelsOfPinsGoAround() {
        val before = schematicOf(
            unit(1),
            unit(2),
            label("A", 0, 10_000),
            wire(1000, 10_000, 3000, 10_000),
            label("B", 3000, 10_000),
            label("C", 0, 20_000),
        )
        val (first, second) = before.sheet.items.handles.toList()
        val pins = listOf(PinOf(first, "1"), PinOf(first, "2"), PinOf(second, "3"))
        assertEquals(listOf("B", "C", "A"), before.after(SwapPinLabels(PATH, pins, Uuid.NIL)).labels)
        refused(before, SwapPinLabels(PATH, listOf(PinOf(first, "1"), PinOf(second, "4")), Uuid.NIL))
        val doubled = before.after(AddItems(PATH, listOf(label("D", 1000, 10_000)), Uuid.NIL))
        refused(doubled, SwapPinLabels(PATH, pins, Uuid.NIL))
    }

    @Test
    fun labelsOfUnitsGoAround() {
        val labels = (1..3).flatMap { listOf(label("A$it", 0, 10_000 * it), label("B$it", 1000, 10_000 * it)) }.toTypedArray()
        val before = schematicOf(unit(1), unit(2), unit(3), *labels)
        val units = before.sheet.items.handles.toList().take(3)
        assertEquals(listOf("A3", "B3", "A1", "B1", "A2", "B2"), before.after(SwapUnitLabels(PATH, units, Uuid.NIL)).labels)
        refused(before, SwapUnitLabels(PATH, units.take(1), Uuid.NIL))
        val other = schematicOf(unit(1), unit(2, "U2"), *labels)
        refused(other, SwapUnitLabels(PATH, other.sheet.items.handles.toList().take(2), Uuid.NIL))
    }

    @Test
    fun sheetsGetPinsForTheLabelsInThem() {
        fun inside(text: String, shape: LabelShape) = label(text, 0, 0, Label.Kind.HIERARCHICAL).copy(shape = shape)
        val names =
            listOf("d", "b", "a", "b").map { inside(it, LabelShape.INPUT) } + inside("out", LabelShape.OUTPUT) + label("local", 0, 0)
        val part = part(0, 0, 200_000, 60_000, Point(0, 25_400) to SheetSide.LEFT)
            .copy(fields = listOf(Field(FieldKind.SHEET_FILE, "Sheetfile", styled("b.kicad_sch"))))
        val sheet = part.copy(pins = part.pins.map { it.copy(content = styled("d")) })
        val before = schematicOf(sheet, files = mapOf("b.kicad_sch" to sheetOf(names)))
        val after = before.after(AddSheetPins(PATH, before.sheet.items.handles[0], Uuid.NIL)).sheet.items.items.single() as Sheet
        assertEquals(
            listOf(
                Triple("d", Point(0, 25_400), SheetSide.LEFT),
                Triple("a", Point(0, 50_800), SheetSide.LEFT),
                Triple("b", Point(0, 76_200), SheetSide.LEFT),
                Triple("out", Point(200_000, 25_400), SheetSide.RIGHT),
            ),
            after.pins.map { Triple(it.name, it.at, it.side) },
        )
        assertEquals(Point(200_000, 101_600) to LabelShape.OUTPUT, after.size to after.pins.last().shape)
        val full = schematicOf(after, files = before.files - PATH)
        refused(full, AddSheetPins(PATH, full.sheet.items.handles[0], Uuid.NIL))
    }

    @Test
    fun labelsAreCountedOnAsTheyAreRepeated() {
        val before = schematicOf(label("D09", 0, 0), wire(0, 0, 500, 0))
        val once = before.after(RepeatItems(PATH, before.sheet.items.handles.toSet(), Point(0, 1000), Uuid.NIL))
        val twice = once.after(RepeatItems(PATH, once.sheet.items.handles.toList().takeLast(2).toSet(), Point(0, 1000), Uuid.random()))
        assertEquals(listOf("D09", "D10", "D11"), twice.labels)
        assertEquals(3, twice.sheet.lines.size)
        assertNull(twice.sheet.items.items.groupBy { it.id }.values.find { it.size > 1 })
        assertEquals(
            listOf("A0", "A/B", "x8y", "99999999999999999999"),
            listOf("A0", "A/B", "x9y", "99999999999999999999").map {
                countedOn(it, -1)
            },
        )
    }
}
