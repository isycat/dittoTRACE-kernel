package dittotrace.board.format

import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardItem
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.board.FootprintOverrides
import dittotrace.board.GeneratedTable
import dittotrace.board.LocalGrid
import dittotrace.board.NetItem
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.ReferencePoint
import dittotrace.board.SchematicOrigin
import dittotrace.board.TurnOver
import dittotrace.board.Zone
import dittotrace.board.origin
import dittotrace.board.renewed
import dittotrace.board.withOwnItemsFlipped
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.LineStyle
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.drawing.format.GivenIds
import dittotrace.drawing.format.IdMixer
import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.geometry.normalized
import dittotrace.model.Uuid

/** What a part says itself of what footprints have as attributes, since it differs from part to part. */
internal val PART_ATTRIBUTES = setOf(
    Footprint.Attribute.BOARD_ONLY,
    Footprint.Attribute.NOT_IN_POSITION_FILES,
    Footprint.Attribute.NOT_IN_BOM,
    Footprint.Attribute.NOT_IN_SIMULATION,
    Footprint.Attribute.NOT_FITTED,
)

/** This part as it is seen from the front of a board with [copperLayers], whichever side it is on. */
internal fun Footprint.fromFront(copperLayers: Int): Footprint {
    val plain = if (pads.any { it.isNumberUnkept }) copy(pads = pads.map { if (it.isNumberUnkept) it.copy(number = "") else it }) else this
    return if (isOnBack) plain.withOwnItemsFlipped(TurnOver(Flip.TOP_BOTTOM, copperLayers)) else plain
}

/** Whether the pad has a number that footprint files do not have for its kind, as when it was of another kind before. */
private val Pad.isNumberUnkept: Boolean get() = number.isNotEmpty() && (kind == Pad.Kind.HOLE || isAperture)

/**
 * What this part, seen from the front, has in common with others of its footprint: all but its place, its fields, its nets and what
 * else it says itself. What looks the same is the same in it. It is in the order of the file, and has only the ids that something in the footprint names, worked out anew.
 */
internal fun Footprint.contents(): Footprint {
    val plain = copy(
        id = Uuid.NIL,
        transform = Transform(),
        fields = emptyList(),
        pads = BoardOrder.pads.sorted(pads.map { it.contents() }),
        drawings = BoardOrder.drawings.sorted(drawingsAsSeen()),
        points = BoardOrder.points.sorted(points),
        zones = BoardOrder.zones.sorted(zones.map { it.contents() }),
        origin = SchematicOrigin(),
        componentClasses = emptyList(),
        overrides = FootprintOverrides(),
        attributes = attributes - PART_ATTRIBUTES,
        variants = emptyMap(),
        comments = emptyList(),
        isPlaced = false,
        isLocked = false,
        properties = emptyMap(),
    )
    if (groups.isEmpty() && constraints.isEmpty()) return plain.renewed { Uuid.NIL }
    val named = HashSet<Uuid>()
    for (group in groups) named += group.members + group.id
    for (constraint in constraints) constraint.members.mapTo(named) { it.id }
    val ids = plain.contentIds()
    return plain.renewed { id -> if (id in named) ids[id] ?: Uuid.NIL else Uuid.NIL }
}

/** The drawings of this part, seen from the front, as they are in its file, but in the order that they have here. */
internal fun Footprint.drawingsAsSeen(): List<BoardDrawing> = drawings.map { it.contents().asSeen(canTurn = constraints.isEmpty()) }

internal fun Zone.contents(): Zone = copy(net = Nets.NONE, isFilled = false, fills = emptyMap())

internal fun Pad.contents(): Pad = copy(
    net = Nets.NONE,
    pinName = "",
    pinType = "",
    zoneLayers = null,
)

internal fun BoardDrawing.contents(): BoardDrawing = when (this) {
    is BoardShape -> copy(net = Nets.NONE)
    else -> withDrawnTexts { null }
}

/**
 * This as any other that looks the same, as lines and texts can be turned by half in parts that are otherwise alike. Lines are only turned
 * where nothing can name their ends.
 */
internal fun BoardDrawing.asSeen(canTurn: Boolean): BoardDrawing = when (this) {
    is BoardShape -> if (canTurn) copy(graphic = graphic.asSeen()) else this
    is BoardText -> if (looksTheSameTurned()) copy(content = content.copy(format = content.format.halfTurned())) else this
    else -> this
}

private fun Graphic.asSeen(): Graphic {
    val line = figure as? Figure.Segment ?: return this
    val isEven = startEnding == endEnding && (stroke.style == LineStyle.SOLID || stroke.style == LineStyle.DEFAULT)
    return if (isEven && line.end < line.start) copy(figure = Figure.Segment(line.end, line.start)) else this
}

private fun BoardText.looksTheSameTurned(): Boolean = with(content.format) {
    isKeptUpright && hasStrokeFace && angle.normalized() >= Angle.HALF && isCentred
}

private val TextFormat.isCentred: Boolean get() = horizontal == HorizontalAlign.CENTER && vertical == VerticalAlign.CENTER

private fun TextFormat.halfTurned(): TextFormat = copy(angle = angle.normalized() - Angle.HALF)

/** This footprint with an id for everything in it that follows from what it is, and not from any id it had. */
internal fun Footprint.withContentIds(): Footprint {
    if (items.all { it.id == Uuid.NIL }) return withNewIds()
    val ids = contentIds()
    return renewed { ids[it] ?: it }
}

/** As [contentIds], where no item has an id to tell it by. */
private fun Footprint.withNewIds(): Footprint {
    val given = GivenIds()
    return copy(
        pads = pads.map { it.copy(id = given.unique(it.contentId())) },
        drawings = drawings.map { item -> given.unique(item.contentId()).let { id -> item.renewed { id } } },
        points = points.map { it.copy(id = given.unique(it.contentId())) },
        zones = zones.map { it.copy(id = given.unique(it.contentId())) },
    )
}

private fun Footprint.contentIds(): Map<Uuid, Uuid> {
    val given = GivenIds()
    val ids = HashMap<Uuid, Uuid>()
    for (items in listOf(pads, drawings, points, zones)) for (item in items) ids[item.id] = given.unique(item.contentId())
    for (group in groups) {
        val members = group.members.mapNotNull { ids[it] }.sorted()
        ids[group.id] = given.unique(members.fold(IdMixer(IdMixer.Kind.PART_ITEM).add(group.name)) { mixer, id -> mixer.add(id) }.id())
    }
    for (constraint in constraints) {
        val mixer = IdMixer(IdMixer.Kind.PART_ITEM).add(constraint.kind.name)
        ids[constraint.id] = given.unique(constraint.members.fold(mixer) { all, member -> all.add(ids[member.id] ?: Uuid.NIL) }.id())
    }
    return ids
}

/** The id of an item of a footprint by what it is. That of a pad is the same wherever the pad is, as it goes by its number. */
internal fun BoardItem.contentId(kind: IdMixer.Kind = IdMixer.Kind.PART_ITEM): Uuid {
    if (this is Pad) return IdMixer(IdMixer.Kind.PAD).add(number).id()
    val mixer = IdMixer(kind)
    for (layer in layers) mixer.add(layer.id)
    when (this) {
        is BoardShape -> mixer.add(figure)
        is BoardText -> mixer.add(at).add(content.text)
        is BoardTextBox -> mixer.add(outline).add(content.text)
        is BoardPicture -> mixer.add(at).add(PICTURE)
        is Dimension -> mixer.add(start).add(end)
        is BoardTable -> mixer.add(body.origin ?: Point.ZERO).add(TABLE)
        is GeneratedTable -> mixer.add(body.origin ?: Point.ZERO).add(TABLE)
        is LocalGrid -> mixer.add(at).add(GRID)
        is Barcode -> mixer.add(at).add(text)
        is AlignmentTarget -> mixer.add(at)
        is ReferencePoint -> mixer.add(at)
        is Zone -> outline?.outline?.let(mixer::add)
        else -> mixer.add(checkNotNull(this::class.simpleName))
    }
    return mixer.id()
}

private const val PICTURE = "picture"
private const val TABLE = "table"
private const val GRID = "grid"

/** The shapes of copper of this part, seen from the front, and then its areas, in the order of its file. */
internal fun Footprint.otherCopper(): List<NetItem> {
    val shapes = drawings.filter { it is BoardShape && it.layer.isCopper }.map { it.asSeen(canTurn = constraints.isEmpty()) }
    if (shapes.isEmpty() && zones.isEmpty()) return emptyList()
    return BoardOrder.drawings.sorted(shapes).filterIsInstance<BoardShape>() + BoardOrder.zones.sorted(zones)
}
