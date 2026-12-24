package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.SheetPin
import dittotrace.schematic.SheetSide

/** The parts of small sheets drawn by hand. */
internal const val ENTRY = 25400

internal fun wire(x1: Int, y1: Int, x2: Int, y2: Int) = Line(Uuid.random(), Line.Kind.WIRE, Point(x1, y1), Point(x2, y2))

internal fun bus(x1: Int, y1: Int, x2: Int, y2: Int) = Line(Uuid.random(), Line.Kind.BUS, Point(x1, y1), Point(x2, y2))

internal fun entry(x: Int, y: Int) = BusEntry(Uuid.random(), Point(x, y), Point(ENTRY, ENTRY))

internal fun dot(x: Int, y: Int) = Junction(Uuid.random(), Point(x, y))

internal fun label(text: String, x: Int, y: Int, kind: Label.Kind = Label.Kind.LOCAL) =
    Label(Uuid.random(), kind, styled(text), Point(x, y))

internal fun sheetOf(items: List<SchematicItem>) = SheetFile(Uuid.random(), items = Table.of(items))

internal fun draftOf(vararg items: SchematicItem) = SheetDraft(sheetOf(items.asList()), Uuid.NIL)

internal fun SheetFile.edited(change: SheetDraft.() -> Unit): SheetFile = SheetDraft(this, Uuid.NIL).apply(change).done()

internal val SheetDraft.all: List<SchematicItem> get() = done().items.items
internal val SheetDraft.handles: List<Int> get() = done().items.handles.asList()

/** A sheet with a pin at each of [pins], on the sides they are at. */
internal fun part(x: Int, y: Int, width: Int, height: Int, vararg pins: Pair<Point, SheetSide>) = Sheet(
    Uuid.random(),
    Point(x, y),
    Point(width, height),
    fields = emptyList(),
    pins = pins.map { (at, side) -> SheetPin(Uuid.random(), styled("P"), at, side) },
)

/** The lines of a sheet as pairs of ends, the lesser first, in order. */
internal val SheetFile.lines: List<Pair<Point, Point>>
    get() = items.items.filterIsInstance<Line>().map { minOf(it.start, it.end) to maxOf(it.start, it.end) }
        .sortedWith(compareBy({ it.first }, { it.second }))

internal val SheetFile.dots: List<Point> get() = items.items.filterIsInstance<Junction>().map { it.at }.sorted()
