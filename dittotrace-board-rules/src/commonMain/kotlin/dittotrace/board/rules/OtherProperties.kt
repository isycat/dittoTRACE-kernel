package dittotrace.board.rules

import dittotrace.barcode.Redundancy
import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.BoardPicture
import dittotrace.board.BoardTable
import dittotrace.board.DrillMap
import dittotrace.board.GeneratedTable
import dittotrace.board.LocalGrid
import dittotrace.board.ReferencePoint
import dittotrace.board.TableBody
import dittotrace.board.TableUnit
import dittotrace.board.Via
import dittotrace.board.rules.RuleValue.Companion.of
import dittotrace.board.view.PlacedItem
import dittotrace.drawing.box
import dittotrace.geometry.Box
import dittotrace.model.Layer

private fun PropertyList.addTable(kind: ItemKind, body: (PlacedItem) -> TableBody) = section(kind, cast = body) {
    say("External Border") { of(it.hasBorder) }
    say("Header Border") { of(it.hasHeaderLine) }
    say("Border Width") { of(it.border.width) }
    say("Border Style") { lineStyle(it.border.style) }
    say("Border Color") { given(kind == ItemKind.TABLE) { of(it.border.color.toCss()) } }
    say("Row Separators") { of(it.hasRowLines) }
    say("Cell Separators") { given(kind == ItemKind.TABLE) { of(it.hasColumnLines) } }
    say("Column Separators") { given(kind == ItemKind.GENERATED_TABLE) { of(it.hasColumnLines) } }
    say("Separators Width") { of(it.separators.width) }
    say("Separators Style") { lineStyle(it.separators.style) }
    say("Separators Color") { given(kind == ItemKind.TABLE) { of(it.separators.color.toCss()) } }
    fun corner(name: String, value: (Box) -> Int) = place(name) { table ->
        table.cells.firstOrNull()?.box?.outline?.let { of(value(it.box())) } ?: RuleValue.Missing
    }
    corner("Start X") { it.left }
    corner("Start Y") { it.top }
    corner("Position X") { it.left }
    corner("Position Y") { it.top }
}

private fun PropertyList.addGeneratedTables() = section(ItemKind.GENERATED_TABLE, cast = { it.item as GeneratedTable }) {
    say("Units") {
        of(
            when (it.unit) {
                TableUnit.MILLIMETRE -> "Millimeters"
                TableUnit.INCH -> "Inches"
                TableUnit.MIL -> "Mils"
            },
        )
    }
    say("Decimal Places") { of(it.precision) }
    say("Row Height") { of(it.body.rowHeights.firstOrNull() ?: 0) }
    fun holes(name: String, value: (GeneratedTable.Holes) -> Boolean) =
        say(name) { (it.source as? GeneratedTable.Holes)?.let { holes -> of(value(holes)) } ?: RuleValue.Missing }
    holes("Show Totals") { it.hasTotals }
    holes("Plated Holes") { it.filter.plated }
    holes("Non-plated Holes") { it.filter.unplated }
    holes("Vias") { it.filter.vias }
    holes("Slots") { it.filter.slots }
    holes("Backdrills") { it.filter.backDrills }
    holes("Castellated") { it.filter.castellated }
}

private fun PropertyList.addGrids() = section(ItemKind.GRID, cast = { it.item as LocalGrid }) {
    place("Position X") { of(it.at.x) }
    place("Position Y") { of(it.at.y) }
    say("Grid Type") { of(if (it.pitch is LocalGrid.Square) "Cartesian" else "Polar") }
    say("Orientation") { of(it.rotation.degrees) }
    fun square(name: String, value: (LocalGrid.Square) -> Int) =
        say(name) { (it.pitch as? LocalGrid.Square)?.let { pitch -> of(value(pitch)) } ?: RuleValue.Missing }
    square("Extent X") { it.extent.x }
    square("Extent Y") { it.extent.y }
    square("Spacing X") { it.spacing.x }
    square("Spacing Y") { it.spacing.y }
    fun polar(name: String, value: (LocalGrid.Polar) -> RuleValue) =
        say(name) { (it.pitch as? LocalGrid.Polar)?.let(value) ?: RuleValue.Missing }
    polar("Radius Extent") { of(it.radius) }
    polar("Radius Spacing") { of(it.ringSpacing) }
    polar("Phi Extent") { of(it.sweep.degrees) }
    polar("Phi Spacing") { of(it.angleSpacing.degrees) }
    say("Priority") { of(it.priority) }
    say("Tick Interval") { of(it.tickInterval) }
    say("Affects Cursor Snap") { of(it.guidesCursor) }
    say("Affects Routing") { of(it.guidesTracks) }
    say("Affects Placement") { of(it.guidesFootprints) }
}

private fun PropertyList.addBarcodes() = section(ItemKind.BARCODE, cast = { it.item as Barcode }) {
    place("Position X") { of(it.at.x) }
    place("Position Y") { of(it.at.y) }
    say("Text") { of(it.text) }
    say("Show Text") { of(it.showsText) }
    say("Text Size") { of(it.textHeight) }
    say("Width") { of(it.size.x) }
    say("Height") { of(it.size.y) }
    say("Orientation") { of(it.angle.degrees) }
    say("Barcode Type") {
        of(
            when (it.kind) {
                Barcode.Kind.CODE_39 -> "CODE_39"
                Barcode.Kind.CODE_128 -> "CODE_128"
                Barcode.Kind.DATA_MATRIX -> "DATA_MATRIX"
                Barcode.Kind.QR -> "QR_CODE"
                Barcode.Kind.MICRO_QR -> "MICRO_QR_CODE"
            },
        )
    }
    say("Error Correction") {
        given(it.kind == Barcode.Kind.QR || it.kind == Barcode.Kind.MICRO_QR) {
            of(
                when (it.redundancy) {
                    Redundancy.LOW -> "L (Low)"
                    Redundancy.MEDIUM -> "M (Medium)"
                    Redundancy.QUARTER -> "Q (Quartile)"
                    Redundancy.HIGH -> "H (High)"
                },
            )
        }
    }
    say("Knockout") { of(it.isKnockout) }
    say("Margin X") { given(it.isKnockout) { of(it.margin.x) } }
    say("Margin Y") { given(it.isKnockout) { of(it.margin.y) } }
}

internal fun PropertyList.addOthers() {
    addTable(ItemKind.TABLE) { (it.item as BoardTable).body }
    addTable(ItemKind.GENERATED_TABLE) { (it.item as GeneratedTable).body }
    addGeneratedTables()
    addGrids()
    addBarcodes()
    section(ItemKind.PICTURE, cast = { it.item as BoardPicture }) {
        place("Position X") { of(it.at.x) }
        place("Position Y") { of(it.at.y) }
        say("Scale") { of(it.scale) }
        say("Orientation") { of(it.rotation.degrees) }
        say("Opacity") { of(it.opacity) }
    }
    add(ItemKind.PICTURE, "Width") { item, _ -> of(item.box.width.toInt()) }
    add(ItemKind.PICTURE, "Height") { item, _ -> of(item.box.height.toInt()) }
    add(ItemKind.PICTURE, "Associated Layer") { item, facts ->
        item.layers.firstOrNull()?.let { of(facts.layerName(it)) }
            ?: RuleValue.Missing
    }
    section(ItemKind.TARGET, cast = { it.item as AlignmentTarget }) {
        place("Position X") { of(it.at.x) }
        place("Position Y") { of(it.at.y) }
        say("Size") { of(it.size) }
        say("Width") { of(it.width) }
    }
    section(ItemKind.POINT, cast = { it.item as ReferencePoint }) {
        place("Position X") { of(it.at.x) }
        place("Position Y") { of(it.at.y) }
        say("Size") { of(it.size) }
    }
    section(ItemKind.DRILL_MAP, cast = { it.item as DrillMap }) {
        place("Offset X") { of(it.offset.x) }
        place("Offset Y") { of(it.offset.y) }
        say("Symbol Size") { of(it.markSize) }
        say("Outline Slots") { of(it.outlinesSlots) }
        say("Guide Cross") { of(it.hasGuideCross) }
    }
    // Groups and generators are never asked about, but rules may name what they have.
    for (name in NAMES_OF_GENERATORS) add(ItemKind.GENERATOR, name) { _, _ -> RuleValue.Missing }
}

private val NAMES_OF_GENERATORS = listOf(
    "Update Order", "Tuning Mode", "Min Amplitude", "Max Amplitude", "Initial Side", "Min Spacing", "Corner Radius %", "Target Length",
    "Target Delay", "Target Skew", "Target Skew Delay", "Override Custom Rules", "Single-sided", "Rounded", "Start Layer", "End Layer",
    "Style", "Use Netclass Values", "Via Diameter", "Via Hole", "Pitch", "Copper-filled", "Capped", "Drill", "Layout", "Mode", "Seed",
    "Guarded Net", "Hole Span", "Font Name", "Font Size", "Column Width",
)
