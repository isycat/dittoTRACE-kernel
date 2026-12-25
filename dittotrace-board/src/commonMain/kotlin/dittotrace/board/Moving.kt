package dittotrace.board

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Transform
import dittotrace.geometry.normalized
import dittotrace.geometry.rotated

/** This item moved by [way]. What only names others, such as a group, stays. */
fun BoardItem.moved(way: Point): BoardItem = when (this) {
    is TrackSegment -> copy(start = start + way, end = end + way)
    is TrackArc -> copy(start = start + way, mid = mid + way, end = end + way)
    is Via -> copy(at = at + way)
    is Pad -> copy(at = at + way)
    is Footprint -> copy(
        transform = transform.copy(offset = at + way),
        fields = fields.map { if (it.text.drawn == null) it else it.copy(text = it.text.withDrawnMoved(way)) },
        drawings = drawings.map { it.withDrawnMoved(way) },
    )
    is Generator -> copy(values = values.mapValues { (_, value) -> value.changed({ it + way }, { it.moved(way) }) })
    is DrillMap -> copy(offset = offset + way)
    is BoardDrawing -> (placedFreely(Transform(way)) as BoardDrawing).withDrawnMoved(way)
    else -> placedFreely(Transform(way))
}

/** The glyphs that a file has for a text are where they are on the board, so they move with it. */
private fun BoardDrawing.withDrawnMoved(way: Point): BoardDrawing = when (this) {
    is BoardText -> withDrawnMoved(way)
    is BoardTextBox -> copy(drawn = drawn?.moved(way))
    is Dimension -> copy(text = text.withDrawnMoved(way))
    else -> this
}

private fun BoardText.withDrawnMoved(way: Point): BoardText = copy(drawn = drawn?.moved(way))

private fun DrawnText.moved(way: Point) = DrawnText(text, angle, polygons.map { it.moved(way) })

/** This item turned by [angle] about [center]. */
fun BoardItem.rotated(center: Point, angle: Angle): BoardItem {
    fun turned(p: Point) = p.rotated(center, angle)
    return when (this) {
        is TrackSegment -> copy(start = turned(start), end = turned(end))
        is TrackArc -> copy(start = turned(start), mid = turned(mid), end = turned(end))
        is Via -> copy(at = turned(at))
        is Pad -> copy(at = turned(at), angle = (this.angle + angle).normalized())
        is Footprint -> copy(
            transform = transform.copy(offset = turned(at), rotation = (transform.rotation + angle).normalized()),
        )
        is Generator -> copy(values = values.mapValues { (_, value) -> value.changed(::turned) { it.rotated(angle, center) } })
        is Dimension -> rotated(center, angle)
        // The middle of the turn is put at zero first, so that nothing but the turn itself is rounded.
        else -> placedFreely(Transform(-center)).placedFreely(Transform(center, angle))
    }
}

/** Items on the board itself are not kept the right way up, as texts in footprints can be. */
private fun BoardItem.placedFreely(transform: Transform): BoardItem = when (this) {
    is BoardText -> placed(transform, isUpright = false)
    is Dimension -> placed(transform).let { placed -> (placed as Dimension).copy(text = this.text.placed(transform, isUpright = false)) }
    is BoardDrawing -> placed(transform)
    is Zone -> placed(transform)
    is ReferencePoint -> placed(transform)
    else -> this
}

/** What is measured along an axis of the board is measured along the other one after a quarter turn. */
private fun Dimension.rotated(center: Point, angle: Angle): Dimension {
    val turned = placedFreely(Transform(-center)).placedFreely(Transform(center, angle)) as Dimension
    val kind = turned.kind as? Dimension.Orthogonal ?: return turned
    val degrees = angle.normalized().degrees
    val quarters = when {
        degrees > EIGHTH && degrees <= EIGHTH + QUARTER -> 1
        degrees > EIGHTH + QUARTER && degrees < EIGHTH + 2 * QUARTER -> 2
        degrees >= EIGHTH + 2 * QUARTER && degrees < EIGHTH + 3 * QUARTER -> 3
        else -> return turned
    }
    val turnsBack = when (quarters) {
        1 -> kind.isVertical
        2 -> true
        else -> !kind.isVertical
    }
    return turned.copy(
        kind = kind.copy(
            isVertical = if (quarters == 2) kind.isVertical else !kind.isVertical,
            height = if (turnsBack) -kind.height else kind.height,
        ),
    )
}

private const val QUARTER = 90.0
private const val EIGHTH = 45.0

internal fun Generator.Value.changed(point: (Point) -> Point, line: (Polyline) -> Polyline): Generator.Value = when (this) {
    is Generator.Place -> Generator.Place(point(at))
    is Generator.Path -> Generator.Path(line(this.line))
    else -> this
}

/** The areas of a net on a layer moved by [way]. */
fun ZoneFill.moved(way: Point): ZoneFill = ZoneFill(polygons.moved(way), islands)

/**
 * This footprint grown by [factorX] along its own x axis and [factorY] along its own y axis, with [fixed] of the board staying where it
 * is. Its zones have to be filled again.
 */
fun Footprint.rescaled(fixed: Point, factorX: Double, factorY: Double): Footprint = copy(
    transform = transform.rescaledAround(fixed, factorX, factorY),
    zones = zones.map { if (it.fills.isEmpty()) it else it.copy(fills = emptyMap()) },
)

/** This footprint with the place [own] of its own frame as its place, and all that it is made of where it was on the board. */
fun Footprint.anchoredAt(own: Point): Footprint {
    val way = -own
    val inSpace = Vector(way.x / MILLIMETRE, -way.y / MILLIMETRE, 0.0)
    fun ModelPlace.moved() = copy(offset = Vector(offset.x + inSpace.x, offset.y + inSpace.y, offset.z))
    return copy(
        transform = transform.copy(offset = transform.apply(own)),
        fields = fields.map { it.copy(text = it.text.placed(Transform(way), isUpright = false)) },
        pads = pads.map { it.copy(at = it.at + way) },
        drawings = drawings.map { it.placedFreely(Transform(way)) as BoardDrawing },
        points = points.map { it.copy(at = it.at + way) },
        zones = zones.map { it.placed(Transform(way)) },
        models = models.map { model ->
            when (model) {
                is FileModel -> model.copy(place = model.place.moved())
                is ExtrudedModel -> model.copy(place = model.place.moved())
            }
        },
    )
}

private const val MILLIMETRE = 1_000_000.0
