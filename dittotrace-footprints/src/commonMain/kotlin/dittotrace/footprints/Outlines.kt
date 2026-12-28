package dittotrace.footprints

import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.PlacedPad
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.box
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.Transform
import dittotrace.geometry.outline
import dittotrace.geometry.simplify
import dittotrace.geometry.unite
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.random.Random

/** Which way round a part goes is shown by a mark at its first pad, by an open box around that, or not at all. */
enum class Orientation { MARK, OPEN_BOX, NONE }

/** The box of the part, as the drawing on the fabrication layer shows it. Null where there is none. */
fun Footprint.bodyBox(): Box? = shapesOn(Layer.FRONT_FABRICATION).fold(Box.EMPTY) { box, shape -> box.merged(shape.figure.box()) }
    .takeIf { !it.isEmpty && it.width > 0 && it.height > 0 }

private fun Footprint.shapesOn(layer: Layer): List<BoardShape> = drawings.filterIsInstance<BoardShape>().filter { it.layer == layer }

/** This with [shapes] on [layer] in place of all that were drawn there. Texts stay. */
private fun Footprint.withShapes(layer: Layer, shapes: List<BoardShape>): Footprint {
    val gone = shapesOn(layer).mapTo(HashSet()) { it.id }
    return copy(
        drawings = drawings.filter { it.id !in gone } + shapes,
        groups = groups.map { group -> if (group.members.any(gone::contains)) group.copy(members = group.members - gone) else group },
        constraints = constraints.filter { constraint -> constraint.members.none { it.id in gone } },
    )
}

private fun line(figure: Figure, width: Int, layer: Layer, random: Random, fill: Fill = Fill.NONE) =
    BoardShape(Uuid.random(random), Graphic(figure, Stroke(width), fill), layer)

/**
 * This with a new courtyard [margin] around the pads and the [body] of the part. It follows the rows of pads on each
 * side of the body, and is one box for parts with two pads.
 */
fun Footprint.withCourtyard(
    margin: Int,
    body: Box? = bodyBox(),
    style: FootprintStyle = FootprintStyle.USUAL,
    random: Random = Random.Default,
): Footprint {
    val boxes = rowBoxes(body).map { it.inflated(margin).outwards(style.grid) }
    if (boxes.isEmpty()) return withShapes(Layer.FRONT_COURTYARD, emptyList())
    val area = PolygonSet(boxes.first())
    boxes.drop(1).forEach { area.unite(PolygonSet(it)) }
    val outline = area.polygons.singleOrNull()?.outline?.copy()?.apply { simplify() }
    val figure = if (outline == null || outline.size == CORNERS_OF_BOX) {
        boxes.reduce(Box::merged).let { Figure.Rectangle(it.origin, it.end) }
    } else {
        Figure.Polygon(outline)
    }
    return withShapes(Layer.FRONT_COURTYARD, listOf(line(figure, style.courtyardWidth, Layer.FRONT_COURTYARD, random)))
}

/** The boxes of the body and of the pads that stick out of it on each side. */
private fun Footprint.rowBoxes(body: Box?): List<Box> {
    val pads = pads.map { PlacedPad(it, Transform()).box }
    if (body == null) return listOfNotNull(pads.reduceOrNull(Box::merged))
    if (pads.size <= 2) return listOf(pads.fold(body, Box::merged))
    val sides = pads.groupBy { pad ->
        val out = listOf(body.left - pad.left, pad.right - body.right, body.top - pad.top, pad.bottom - body.bottom)
        out.max().let { if (it <= 0) null else out.indexOf(it) }
    }
    return listOf(body) + sides.filterKeys { it != null }.values.map { it.reduce(Box::merged) }
}

private fun Box.outwards(grid: Int): Box {
    fun down(value: Int) = value.floorDiv(grid) * grid
    fun up(value: Int) = -(-value).floorDiv(grid) * grid
    return Box(down(left), down(top), up(right), up(bottom))
}

/** This with the [body] of the part drawn on the fabrication layer, with a corner cut off next to the first pad where it is to be told. */
fun Footprint.withBody(
    body: Box,
    orientation: Orientation = Orientation.MARK,
    style: FootprintStyle = FootprintStyle.USUAL,
    random: Random = Random.Default,
): Footprint {
    val first = firstPad?.takeIf { orientation != Orientation.NONE }?.at
    val figure = if (first == null) {
        Figure.Rectangle(body.origin, body.end)
    } else {
        val cut = minOf(LARGEST_CUT, (minOf(body.width, body.height) / CUT_PART).toInt())
        val isRight = first.x > body.center.x
        val isLow = first.y > body.center.y
        Figure.Polygon(Polyline(body.cornersWithout(cut, isRight, isLow), closed = true))
    }
    return withShapes(Layer.FRONT_FABRICATION, listOf(line(figure, style.fabricationWidth, Layer.FRONT_FABRICATION, random)))
}

private fun Box.cornersWithout(cut: Int, isRight: Boolean, isLow: Boolean): List<Point> = buildList {
    fun corner(x: Int, y: Int, toX: Int, toY: Int, isCut: Boolean) =
        if (isCut) addAll(listOf(Point(x, y + toY * cut), Point(x + toX * cut, y))) else add(Point(x, y))
    corner(left, top, 1, 1, !isRight && !isLow)
    if (isRight && !isLow) addAll(listOf(Point(right - cut, top), Point(right, top + cut))) else add(Point(right, top))
    corner(right, bottom, -1, -1, isRight && isLow)
    if (!isRight && isLow) addAll(listOf(Point(left + cut, bottom), Point(left, bottom - cut))) else add(Point(left, bottom))
}

/** This with the edges of the [body] on the silk, as far as pads leave room for them, and what shows which way round the part goes. */
fun Footprint.withSilk(
    body: Box,
    orientation: Orientation = Orientation.MARK,
    style: FootprintStyle = FootprintStyle.USUAL,
    random: Random = Random.Default,
): Footprint {
    val layer = Layer.FRONT_SILK
    val mark = if (orientation == Orientation.MARK) PinMark(this, body, style).figure() else null
    val lines = if (orientation == Orientation.OPEN_BOX) {
        listOf(openBox(body, style))
    } else {
        val marks = listOfNotNull(mark?.let { SimplePolygon(it.line) })
        // Between the pads of small chips there is only room for silk that comes nearer to them.
        edges(body, marks, style).ifEmpty { edges(body, marks, style.copy(silkGap = style.silkGap / 2)) }
    }
    val shapes = lines.map { line(it, style.silkWidth, layer, random) } +
        listOfNotNull(mark?.let { line(it, style.silkWidth, layer, random, Fill(Fill.Kind.OUTLINE)) })
    return withShapes(layer, shapes)
}

private fun Footprint.edges(body: Box, marks: List<Shape>, style: FootprintStyle): List<Figure> {
    val around = body.inflated(style.silkOffset)
    val offPads = SilkCutter(openShapes(), style.silkGap, style.leastSilk)
    val offMarks = SilkCutter(marks, style.silkWidth, style.leastSilk)
    val corners = listOf(around.origin, Point(around.right, around.top), around.end, Point(around.left, around.bottom))
    return corners.indices.map { Figure.Segment(corners[it], corners[(it + 1) % corners.size]) }
        .flatMap { offPads.cut(it, style.silkWidth) }
        .flatMap { offMarks.cut(it, style.silkWidth) }
}

/** A box around the first pad that is open on the other side of the part. */
private fun Footprint.openBox(body: Box, style: FootprintStyle): Figure {
    val first = firstPad?.let { PlacedPad(it, Transform()).box } ?: body
    val off = style.silkGap + style.silkWidth / 2
    val pads = padBox().inflated(off)
    val around = body.inflated(style.silkOffset)
    val top = minOf(pads.top, around.top)
    val bottom = maxOf(pads.bottom, around.bottom)
    return if (first.center.x <= body.center.x) {
        val left = minOf(pads.left, around.left)
        Figure.Polygon(Polyline(listOf(Point(body.right, top), Point(left, top), Point(left, bottom), Point(body.right, bottom))))
    } else {
        val right = maxOf(pads.right, around.right)
        Figure.Polygon(Polyline(listOf(Point(body.left, top), Point(right, top), Point(right, bottom), Point(body.left, bottom))))
    }
}

/** This with a mark at the first pad beside what is on the silk already. The same footprint where there is no room for one. */
fun Footprint.withPinMark(style: FootprintStyle = FootprintStyle.USUAL, random: Random = Random.Default): Footprint {
    val mark = PinMark(this, bodyBox(), style).figure() ?: return this
    return copy(drawings = drawings + line(mark, style.silkWidth, Layer.FRONT_SILK, random, Fill(Fill.Kind.OUTLINE)))
}

/** This without the parts of the lines on the silk that are nearer to pads than [FootprintStyle.silkGap]. */
fun Footprint.withSilkOffPads(style: FootprintStyle = FootprintStyle.USUAL, random: Random = Random.Default): Footprint {
    val cutters = listOf(Layer.FRONT_SILK to openShapes(), Layer.BACK_SILK to openShapes(isOnBack = true)).associate { (layer, shapes) ->
        layer to SilkCutter(shapes, style.silkGap, style.leastSilk)
    }
    return copy(
        drawings = drawings.flatMap { shape ->
            val cutter = (shape as? BoardShape)?.let { cutters[it.layer] }
            if (cutter == null || shape.graphic.fill.kind != Fill.Kind.NONE) return@flatMap listOf(shape)
            cutter.cut(shape.figure, shape.graphic.stroke.width).mapIndexed { i, figure ->
                val id = if (i == 0) shape.id else Uuid.random(random)
                if (figure === shape.figure) shape else shape.copy(id = id, graphic = shape.graphic.copy(figure = figure))
            }
        },
    )
}

/**
 * This with its reference over the part and its value under it, clear of all else, and the reference once more in the [body] on the
 * fabrication layer.
 */
fun Footprint.withNames(body: Box? = bodyBox(), style: FootprintStyle = FootprintStyle.USUAL, random: Random = Random.Default): Footprint {
    val whole = drawings.filterIsInstance<BoardShape>().fold(padBox()) { box, shape -> box.merged(shape.figure.box()) }
    val off = style.textSize / 2 + style.silkGap
    fun text(text: String, at: Point, layer: Layer, format: TextFormat, id: Uuid = Uuid.random(random)) =
        BoardText(id, StyledText(text, format), at, layer)
    val usual = TextFormat(Point(style.textSize, style.textSize), thickness = style.textWidth, isKeptUpright = true)
    fun field(name: String, value: String, at: Point, layer: Layer): FootprintField {
        val before = field(name)
        val shown = text(before?.value?.ifEmpty { null } ?: value, at, layer, usual, before?.text?.id ?: Uuid.random(random))
        return FootprintField(name, shown, before?.isVisible ?: true)
    }
    val x = whole.center.x
    val names = listOf(
        field(FootprintField.REFERENCE, "REF**", Point(x, whole.top - off).nearest(style.grid), Layer.FRONT_SILK),
        field(FootprintField.VALUE, source.name, Point(x, whole.bottom + off).nearest(style.grid), Layer.FRONT_FABRICATION),
    )
    val isInside = drawings.any { it is BoardText && it.content.text == INNER_REFERENCE }
    val inside = body?.takeIf { !isInside }?.let { box ->
        val isUpright = box.height > box.width
        val (along, across) = if (isUpright) box.height to box.width else box.width to box.height
        val fitting = minOf(style.textSize.toLong(), along / LETTERS, across * 2 / LINES).toInt()
        val size = fitting.coerceAtLeast(LEAST_TEXT).toNearest(style.grid)
        val format = usual.copy(
            size = Point(size, size),
            thickness = (size.toDouble() * style.textWidth / style.textSize).rounded(),
            angle = if (isUpright) Angle.QUARTER else Angle.ZERO,
        )
        text(INNER_REFERENCE, box.center, Layer.FRONT_FABRICATION, format)
    }
    return copy(
        fields = names + fields.filter { field -> names.none { it.name == field.name } },
        drawings =
        drawings + listOfNotNull(inside),
    )
}

private fun Int.toNearest(grid: Int) = (toDouble() / grid).rounded() * grid

private fun Point.nearest(grid: Int) = Point(x.toNearest(grid), y.toNearest(grid))

private const val INNER_REFERENCE = "\${REFERENCE}"
private const val CORNERS_OF_BOX = 4
private const val LARGEST_CUT = 1_000_000
private const val CUT_PART = 4

/** A reference has about four letters, and takes two thirds of the height at most. */
private const val LETTERS = 4
private const val LINES = 3
private const val LEAST_TEXT = 100_000
