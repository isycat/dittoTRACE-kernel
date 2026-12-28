package dittotrace.board.files

import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardItem
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.CURVE_ERROR
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.board.DrillMap
import dittotrace.board.ExtrudedModel
import dittotrace.board.Footprint
import dittotrace.board.GeneratedTable
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.LocalGrid
import dittotrace.board.Pad
import dittotrace.board.ReferencePoint
import dittotrace.board.TableBody
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneStyle
import dittotrace.board.withScaleApplied
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.PictureDensity
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.endingOutlines
import dittotrace.drawing.lines
import dittotrace.drawing.toPolyline
import dittotrace.files.OlderGraphics
import dittotrace.files.Pieces
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Ellipse
import dittotrace.geometry.Polyline
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.model.Uuid
import kotlin.random.Random

/** Takes away what is new in KiCad 11. */
internal class Before11(private val lost: MutableSet<FormatLoss>) {
    /** What there is in place of items that are gone or are drawn as several. */
    val pieces = Pieces()

    /** What [item] of a board is there. Groups and generators are left as they are, as they are about others. */
    fun item(item: BoardItem): List<BoardItem> {
        if (item.properties.isNotEmpty()) lost += FormatLoss.NOTES
        return when (item) {
            is Footprint -> listOf(footprint(item))
            is BoardDrawing -> drawing(item)
            is Zone -> listOf(zone(item))
            is TrackSegment -> listOf(item.copy(properties = emptyMap()))
            is TrackArc -> listOf(item.copy(properties = emptyMap()))
            is Via -> listOf(item.copy(properties = emptyMap()))
            is ReferencePoint -> listOf(item.copy(properties = emptyMap()))
            is Constraint -> none(item, FormatLoss.CONSTRAINTS)
            is Pad, is Group, is Generator -> listOf(item)
        }
    }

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
        if (!it.transform.hasUnitScale) lost += FormatLoss.SCALES
        it.fields.forEach { field -> check(field.value) }
        return it.withScaleApplied().run {
            copy(
                fields = fields.map { field -> field.copy(text = text(field.text)) },
                pads = pads.map(::pad),
                drawings = drawings.flatMap(::drawing),
                points = points.map { point -> point.copy(properties = emptyMap()) },
                zones = zones.map(::zone),
                groups = groups.map { group -> group.copy(members = pieces.of(group.members), properties = emptyMap()) },
                constraints = emptyList(),
                height = 0,
                attributes = attributes - Footprint.Attribute.NOT_IN_SIMULATION,
                variants = variants,
                models = models.filter { model -> model !is ExtrudedModel },
                properties = emptyMap(),
            )
        }
    }

    private fun content(it: StyledText): StyledText {
        check(it.text)
        return it.copy(format = it.format.withBoldThickness())
    }

    private fun check(text: String) {
        if (NEW_VARIABLES.containsMatchIn(text)) lost += FormatLoss.VARIABLES
    }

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
        is DrillMap -> none(it, FormatLoss.DRILL_MAPS)
        is LocalGrid -> none(it, FormatLoss.LOCAL_GRIDS)
    }

    private fun <T : BoardItem> none(item: BoardItem, loss: FormatLoss): List<T> {
        lost += loss
        pieces.put(item.id, emptyList())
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
        if (graphic.figure is Figure.Ellipse) lost += FormatLoss.SHAPES
        if (graphic.endingOutlines().isNotEmpty()) lost += FormatLoss.LINE_ENDINGS
        val shapes = GRAPHICS.of(graphic).map { graphic -> it.copy(graphic = graphic, properties = emptyMap()) }.withOwnIds(it.id)
        if (shapes.size != 1) pieces.put(it.id, shapes.map { shape -> shape.id })
        return shapes
    }
}

private val GRAPHICS = OlderGraphics(CURVE_ERROR, hasOpenLines = false, noLine = Stroke(0))

/** Names of variables that only KiCad 11 knows. */
private val NEW_VARIABLES = Regex("""\$\{([^}:]*:)?PROPERTY\.|\$\{([^}:]*:)?DRILL_(OPERATIONS|SITES|GROUPS)\}""")

/** These with an id for each: [first] for the first, and others that are the same each time. */
internal fun List<BoardShape>.withOwnIds(first: Uuid): List<BoardShape> {
    val random = Random(first.high xor first.low)
    return mapIndexed { i, shape -> if (i == 0) shape.copy(id = first) else shape.copy(id = Uuid.random(random)) }
}

internal fun BoardShape.with(figure: Figure) = copy(graphic = graphic.copy(figure = figure))
