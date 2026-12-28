package dittotrace.board.files

import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.CURVE_ERROR
import dittotrace.board.Dimension
import dittotrace.board.DrillMap
import dittotrace.board.ExtrudedModel
import dittotrace.board.Footprint
import dittotrace.board.GeneratedTable
import dittotrace.board.LocalGrid
import dittotrace.board.Pad
import dittotrace.board.PadPrimitive
import dittotrace.board.PadStack
import dittotrace.board.RuleArea
import dittotrace.board.SchematicOrigin
import dittotrace.board.TableBody
import dittotrace.board.Zone
import dittotrace.board.ZoneStyle
import dittotrace.board.view.BarcodeForm
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.FontSource
import dittotrace.drawing.Graphic
import dittotrace.drawing.PictureDensity
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.endingOutlines
import dittotrace.drawing.lines
import dittotrace.drawing.toPolyline
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Ellipse
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.model.Uuid
import kotlin.random.Random

/** A footprint as a version of KiCad can hold it, and what was [lost] of it on the way. */
class OlderFootprint(val footprint: Footprint, val lost: Set<FormatLoss>)

/** This without what the files of [format] cannot say. What can be drawn in another way there is. */
fun Footprint.limitedTo(format: FootprintFormat): OlderFootprint {
    if (format == FootprintFormat.KICAD_11) return OlderFootprint(this, emptySet())
    val lost = linkedSetOf<FormatLoss>()
    var footprint = Before11(lost).footprint(this)
    if (format < FootprintFormat.KICAD_10) footprint = Before10(lost).footprint(footprint)
    return OlderFootprint(footprint, lost)
}

/** Takes away what is new in KiCad 11. */
private class Before11(private val lost: MutableSet<FormatLoss>) {
    fun footprint(it: Footprint): Footprint {
        if (it.items.any { item -> item.properties.isNotEmpty() } || it.properties.isNotEmpty()) lost += FormatLoss.NOTES
        if (it.constraints.isNotEmpty()) lost += FormatLoss.CONSTRAINTS
        if (it.height != 0) lost += FormatLoss.HEIGHT
        if (it.models.any { model -> model is ExtrudedModel && model.height > 0 }) lost += FormatLoss.RAISED_BODIES
        val variants = it.variants.mapValues { (_, variant) ->
            if (variant.isNotInSimulation != null) lost += FormatLoss.SIMULATION_SETTINGS
            variant.copy(isNotInSimulation = null)
        }
        if (Footprint.Attribute.NOT_IN_SIMULATION in it) lost += FormatLoss.SIMULATION_SETTINGS
        return it.copy(
            fields = it.fields.map { field -> field.copy(text = text(field.text)) },
            pads = it.pads.map(::pad),
            drawings = it.drawings.flatMap(::drawing),
            points = it.points.map { point -> point.copy(properties = emptyMap()) },
            zones = it.zones.map(::zone),
            groups = it.groups.map { group -> group.copy(properties = emptyMap()) },
            constraints = emptyList(),
            height = 0,
            attributes = it.attributes - Footprint.Attribute.NOT_IN_SIMULATION,
            variants = variants,
            models = it.models.filter { model -> model !is ExtrudedModel },
            properties = emptyMap(),
        )
    }

    private fun content(it: StyledText) = it.copy(format = it.format.withBoldThickness())

    private fun text(it: BoardText) = it.copy(content = content(it.content), properties = emptyMap())

    private fun box(it: BoardTextBox) = it.copy(content = content(it.content), properties = emptyMap())

    private fun table(it: TableBody) = it.copy(
        cells = it.cells.map { cell ->
            if (cell.box.isKnockout) lost += FormatLoss.KNOCKOUT_BOXES
            cell.copy(box = box(cell.box).copy(isKnockout = false))
        },
    )

    private fun pad(it: Pad): Pad {
        if (it.terminal != null) lost += FormatLoss.SIMULATION_SETTINGS
        val kind = when {
            it.kind != Pad.Kind.NOT_PART -> it.kind
            it.hasHole -> Pad.Kind.PLATED_HOLE
            else -> Pad.Kind.EDGE_CONNECTOR
        }
        if (kind != it.kind) lost += FormatLoss.PADS_BESIDE_THE_PART
        return it.copy(kind = kind, terminal = null, properties = emptyMap())
    }

    private fun zone(it: Zone): Zone {
        val isThieving = it.style.mode == ZoneStyle.Mode.THIEVING
        if (isThieving) lost += FormatLoss.THIEVING
        if (it.rule?.repetition != null) lost += FormatLoss.LINKED_AREAS
        return it.copy(
            style = if (isThieving) it.style.copy(mode = ZoneStyle.Mode.SOLID) else it.style,
            rule = it.rule?.copy(repetition = null),
            properties = emptyMap(),
        )
    }

    private fun drawing(it: BoardDrawing): List<BoardDrawing> = when (it) {
        is BoardShape -> shape(it)
        is BoardText -> listOf(text(it))
        is BoardTextBox -> listOf(box(it))
        is BoardTable -> listOf(it.copy(body = table(it.body), properties = emptyMap()))
        is GeneratedTable -> {
            lost += FormatLoss.LIVE_TABLES
            listOf(BoardTable(it.id, table(it.body), it.layer, it.isLocked))
        }
        is BoardPicture -> listOf(picture(it))
        is Dimension -> listOf(it.copy(text = text(it.text), properties = emptyMap()))
        is Barcode -> listOf(it.copy(properties = emptyMap()))
        is AlignmentTarget -> listOf(it.copy(properties = emptyMap()))
        is DrillMap -> none(FormatLoss.DRILL_MAPS)
        is LocalGrid -> none(FormatLoss.LOCAL_GRIDS)
    }

    private fun none(loss: FormatLoss): List<BoardDrawing> {
        lost += loss
        return emptyList()
    }

    private fun picture(it: BoardPicture): BoardPicture {
        if (it.rotation != Angle.ZERO || it.opacity < 1.0) lost += FormatLoss.PICTURE_LOOK
        return it.copy(
            rotation = Angle.ZERO,
            opacity = 1.0,
            scale = it.scale / PictureDensity.of(it.image.array).factor,
            properties = emptyMap(),
        )
    }

    private fun shape(it: BoardShape): List<BoardShape> {
        val graphic = it.graphic
        val plain = it.copy(graphic = Graphic(graphic.figure, graphic.stroke, graphic.fill), properties = emptyMap())
        if (graphic.figure is Figure.Ellipse) lost += FormatLoss.SHAPES
        val endings = graphic.endingOutlines().map { (ending, line) ->
            val stroke = if (ending.stroke.width > 0) ending.stroke else graphic.stroke.takeIf { !line.isClosed } ?: Stroke(0)
            plain.copy(graphic = Graphic(Figure.Polygon(line), stroke, if (line.isClosed) Fill(Fill.Kind.OUTLINE) else Fill.NONE))
        }.flatMap { ending -> if (ending.isOpenLine) ending.sides() else listOf(ending) }
        if (endings.isEmpty()) return figures(graphic.figure).map(plain::with).withOwnIds(it.id)
        lost += FormatLoss.LINE_ENDINGS
        return (graphic.lines(CURVE_ERROR).flatMap(::figures).map(plain::with) + endings).withOwnIds(it.id)
    }

    /** The figures for a [line] that stops short of its endings. */
    private fun figures(line: Shape): List<Figure> = when (line) {
        is ThickSegment -> listOf(Figure.Segment(line.segment.a, line.segment.b))
        is Arc -> listOf(Figure.Arc(line.start, line.mid, line.end, line.center))
        is Ellipse -> line.toPolyline(CURVE_ERROR).segments()
        is Polyline -> line.segments()
        else -> emptyList()
    }

    /** What is drawn in place of [figure]. */
    private fun figures(figure: Figure): List<Figure> {
        if (figure !is Figure.Ellipse) return listOf(figure)
        val line = figure.toPolyline(CURVE_ERROR)
        return if (line.isClosed) listOf(Figure.Polygon(line)) else line.segments()
    }
}

private val BoardShape.isOpenLine: Boolean get() = (figure as? Figure.Polygon)?.line?.isClosed == false

private fun BoardShape.sides(): List<BoardShape> = (figure as Figure.Polygon).line.segments().map(::with)

private fun Polyline.segments(): List<Figure> = (1..<size).map { Figure.Segment(this[it - 1], this[it]) }

/** These with an id for each: [first] for the first, and others that are the same each time. */
private fun List<BoardShape>.withOwnIds(first: Uuid): List<BoardShape> {
    val random = Random(first.high xor first.low)
    return mapIndexed { i, shape -> if (i == 0) shape.copy(id = first) else shape.copy(id = Uuid.random(random)) }
}

private fun BoardShape.with(figure: Figure) = copy(graphic = graphic.copy(figure = figure))

/** Takes away what is new in KiCad 10. */
private class Before10(private val lost: MutableSet<FormatLoss>) {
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
            groups = it.groups.map { group -> group.copy(source = null) },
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
        }.withOwnIds(it.id)
    }

    private fun shape(it: BoardShape): BoardShape {
        val fill = it.graphic.fill
        if (fill.kind.isHatched) lost += FormatLoss.SHAPES
        val plain = if (fill.kind.isHatched) it.copy(graphic = it.graphic.copy(fill = Fill(Fill.Kind.OUTLINE))) else it
        return plain.with(withoutRoundCorners(it.figure))
    }
}
