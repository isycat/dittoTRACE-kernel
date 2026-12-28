package dittotrace.board.files

import dittotrace.board.Barcode
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardShape
import dittotrace.board.BoardTextBox
import dittotrace.board.CURVE_ERROR
import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.PadPrimitive
import dittotrace.board.PadStack
import dittotrace.board.RuleArea
import dittotrace.board.SchematicOrigin
import dittotrace.board.Zone
import dittotrace.board.view.BarcodeForm
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.FontSource
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.toPolyline
import dittotrace.files.Pieces
import dittotrace.geometry.PolygonSet

/** Takes away what is new in KiCad 10. */
internal class Before10(private val lost: MutableSet<FormatLoss>) {
    private val pieces = Pieces()

    fun footprint(it: Footprint): Footprint {
        if (it.points.isNotEmpty()) lost += FormatLoss.POINTS
        if (it.jumpers.isNotEmpty() || it.sameNumbersAreJoined) lost += FormatLoss.JUMPERS
        if (it.variants.isNotEmpty()) lost += FormatLoss.VARIANTS
        if (it.stackup != null) lost += FormatLoss.LAYER_COUNT
        if (it.origin.units.isNotEmpty()) lost += FormatLoss.UNITS
        return it.copy(
            pads = it.pads.map(::pad),
            drawings = it.drawings.flatMap(::drawing),
            points = emptyList(),
            zones = it.zones.map(::zone),
            groups = it.groups.map { group -> group.copy(members = pieces.of(group.members), source = null) },
            origin = it.origin.copy(units = SchematicOrigin().units),
            stackup = null,
            sameNumbersAreJoined = false,
            jumpers = emptyList(),
            variants = emptyMap(),
        )
    }

    private fun pad(it: Pad): Pad {
        if (it.role == Pad.Role.PRESS_FIT) lost += FormatLoss.PRESS_FIT
        if (it.delayInPart != 0) lost += FormatLoss.DELAYS
        return it.copy(
            stack = stack(it.stack),
            role = it.role.takeIf { role -> role != Pad.Role.PRESS_FIT },
            delayInPart = 0,
        )
    }

    private fun stack(it: PadStack): PadStack {
        if (listOfNotNull(it.secondDrill, it.thirdDrill, it.front.mouth, it.back.mouth).isNotEmpty()) lost += FormatLoss.WIDENED_HOLES
        return it.copy(secondDrill = null, thirdDrill = null, front = it.front.copy(mouth = null), back = it.back.copy(mouth = null))
            .withShapes { shape -> shape.copy(primitives = shape.primitives.map(::primitive)) }
    }

    private fun primitive(it: PadPrimitive): PadPrimitive = it.copy(figure = withoutRoundCorners(it.figure))

    private fun withoutRoundCorners(figure: Figure): Figure {
        if (figure !is Figure.Rectangle || figure.cornerRadius == 0) return figure
        lost += FormatLoss.SHAPES
        return Figure.Polygon(figure.toPolyline(CURVE_ERROR))
    }

    private fun zone(it: Zone): Zone {
        val rule = it.rule
        val isOfGroup = rule?.source is RuleArea.PlacementSource.OfGroup
        if (isOfGroup) lost += FormatLoss.LINKED_AREAS
        return it.copy(
            rule = if (isOfGroup) rule.copy(source = RuleArea.PlacementSource.Sheet(""), placesFootprints = false) else rule,
            hatchOffsets = emptyMap(),
        )
    }

    private fun drawing(it: BoardDrawing): List<BoardDrawing> = when (it) {
        is BoardShape -> listOf(shape(it))
        is BoardTextBox -> {
            if (it.isKnockout) lost += FormatLoss.KNOCKOUT_BOXES
            listOf(it.copy(isKnockout = false))
        }
        is Barcode -> printed(it)
        else -> listOf(it)
    }

    /** The modules of a code as polygons. */
    private fun printed(it: Barcode): List<BoardShape> {
        lost += FormatLoss.BARCODES
        val area: PolygonSet = BarcodeForm(it, it.text, FontSource.NONE, it.layer.isBack).area
        return area.polygons.map { polygon ->
            BoardShape(it.id, Graphic(Figure.Polygon(polygon.outline), Stroke(), Fill(Fill.Kind.OUTLINE)), it.layer, isLocked = it.isLocked)
        }.withOwnIds(it.id).also { shapes -> if (shapes.size > 1) pieces.put(it.id, shapes.map { shape -> shape.id }) }
    }

    private fun shape(it: BoardShape): BoardShape {
        val fill = it.graphic.fill
        if (fill.kind.isHatched) lost += FormatLoss.SHAPES
        val plain = if (fill.kind.isHatched) it.copy(graphic = it.graphic.copy(fill = Fill(Fill.Kind.OUTLINE))) else it
        return plain.with(withoutRoundCorners(it.figure))
    }
}
