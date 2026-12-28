package dittotrace.board.format

import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.FootprintOverrides
import dittotrace.board.NetItem
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.ReferencePoint
import dittotrace.board.SchematicOrigin
import dittotrace.board.TurnOver
import dittotrace.board.Zone
import dittotrace.board.renewed
import dittotrace.board.withOwnItemsFlipped
import dittotrace.geometry.Flip
import dittotrace.geometry.Transform
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.containsAll

/** What a part says itself of what footprints have as attributes, since it differs from part to part. */
internal val PART_ATTRIBUTES = setOf(
    Footprint.Attribute.BOARD_ONLY,
    Footprint.Attribute.NOT_IN_POSITION_FILES,
    Footprint.Attribute.NOT_IN_BOM,
    Footprint.Attribute.NOT_IN_SIMULATION,
    Footprint.Attribute.NOT_FITTED,
)

/** This part as it is seen from the front of a board with [copperLayers], whichever side it is on. */
internal fun Footprint.fromFront(copperLayers: Int): Footprint =
    if (isOnBack) withOwnItemsFlipped(TurnOver(Flip.TOP_BOTTOM, copperLayers)) else this

/**
 * What this part, seen from the front, has in common with others of its footprint: all but its place, its fields, its nets and what
 * else it says itself. It is in the order of the file, and has only the ids that something in the footprint names, worked out anew.
 */
internal fun Footprint.contents(): Footprint {
    val plain = copy(
        id = Uuid.NIL,
        transform = Transform(),
        fields = emptyList(),
        pads = pads.map { it.contents() }.sortedWith(FileOrder.pads),
        drawings = drawings.map { it.contents() }.sortedWith(FileOrder.drawings),
        points = points.sortedWith(FileOrder.points),
        zones = zones.map { it.contents() }.sortedWith(FileOrder.zones),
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

internal fun Zone.contents(): Zone = copy(net = Nets.NONE, isFilled = false, fills = emptyMap())

internal fun Pad.contents(): Pad = copy(
    net = Nets.NONE,
    pinName = "",
    pinType = "",
    zoneLayers = null,
    // A hole through all layers goes through those of any other board as well.
    layers = if (hasHole && layers.containsAll(LayerSet.OUTER_COPPER)) layers or LayerSet.ALL_COPPER else layers,
)

internal fun BoardDrawing.contents(): BoardDrawing = when (this) {
    is BoardShape -> copy(net = Nets.NONE)
    else -> withDrawnTexts { null }
}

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
private fun BoardItem.contentId(): Uuid {
    if (this is Pad) return IdMixer(IdMixer.Kind.PAD).add(number).id()
    val mixer = IdMixer(IdMixer.Kind.PART_ITEM)
    for (layer in layers) mixer.add(layer.id)
    when (this) {
        is BoardShape -> mixer.add(figure)
        is BoardText -> mixer.add(at).add(content.text)
        is BoardTextBox -> mixer.add(outline).add(content.text)
        is Barcode -> mixer.add(at).add(text)
        is AlignmentTarget -> mixer.add(at)
        is ReferencePoint -> mixer.add(at)
        is Zone -> outline?.outline?.let(mixer::add)
        else -> mixer.add(checkNotNull(this::class.simpleName))
    }
    return mixer.id()
}

/** The texts that a footprint file has beside what [contents] gives: where the reference and the value of a part usually stand. */
internal val USUAL_FIELDS = listOf(FootprintField.REFERENCE, FootprintField.VALUE)

/** The shapes of copper of this part, seen from the front, and then its areas, in the order of its file. */
internal fun Footprint.otherCopper(): List<NetItem> {
    val shapes = drawings.filter { it is BoardShape && it.layer.isCopper }
    if (shapes.isEmpty() && zones.isEmpty()) return emptyList()
    return shapes.sortedWith(FileOrder.drawings).filterIsInstance<BoardShape>() + zones.sortedWith(FileOrder.zones)
}
