package dittotrace.board.generators

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Drill
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.NetItem
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.Via
import dittotrace.board.find
import dittotrace.board.rules.RuleBook
import dittotrace.board.shape
import dittotrace.board.view.BoardView
import dittotrace.board.view.PadItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.addTo
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.collides
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.copperStack
import kotlin.random.Random

/** The items that [generator] made. */
fun Board.membersOf(generator: Generator): List<BoardItem> = generator.members.mapNotNull { id -> handles[id]?.let(items::get) }

/** The board without [generator] and without what it made. */
fun Board.without(generator: Generator): Board = edited { (generator.members + generator.id).forEach { id -> handles[id]?.let(::remove) } }

/** The net of the copper that is at [p] on one of [layers], the first of them that has any. */
fun BoardView.netAt(p: Point, layers: LayerSet): Int = layers.copperStack().firstNotNullOfOrNull { layer ->
    val found = at(p, layers = LayerSet.of(layer))
    val pad = found.find { it is PadItem && it.item.kind != Pad.Kind.HOLE }
    val item = pad ?: found.find { it is TrackItem || it is ViaItem }
    (item?.net ?: netOfFill(p, layer)).takeIf { it != Nets.NONE }
} ?: Nets.NONE

private fun BoardView.netOfFill(p: Point, layer: Layer): Int {
    var net = Nets.NONE
    forEach(layer, Box(p.x, p.y, p.x, p.y)) { item ->
        val isFill = item is ZoneItem && item.item.rule == null
        if (net == Nets.NONE && isFill && item.shape(layer)?.collides(p, 0) == true) net = item.net
    }
    return net
}

/** The board with [stack] on it, on [net], as the [generator] says it. The generator can be new, or one that is on the board. */
fun RuleBook.withViaStack(stack: ViaStack, generator: Generator, net: Int? = null, random: Random = Random.Default): Board {
    val board = facts.board
    val old = board.membersOf(generator)
    val onNet = net ?: old.firstNotNullOfOrNull { (it as? NetItem)?.net } ?: Nets.NONE
    val new = StackBuilder(this, random).build(stack, onNet)
    if (new.isEmpty()) return board.withGenerator(stack.addTo(generator), old, old)
    return board.withGenerator(stack.addTo(generator), old, StackBuilder.matched(old, new) ?: new)
}

/** The board with the vias of [stitch] on it, as the [generator] says it, which can be new or on the board. Vias that fit stay. */
fun RuleBook.withViaStitch(stitch: ViaStitch, generator: Generator, random: Random = Random.Default): Board {
    val board = facts.board
    val old = board.membersOf(generator)
    val vias = old.filterIsInstance<Via>().sortedBy { it.id }
    val via = (stitch.via ?: usualVia(random)).copy(net = board.nets.find(stitch.net) ?: Nets.NONE, isFree = true)
    val pitch = stitch.pitch ?: maxOf(LEAST_PITCH, 2 * via.width(via.first))
    val whole = stitch.copy(pitch = pitch, via = via.copy(net = Nets.NONE))
    val before = (board.handles[generator.id]?.let(board.items::get) as? Generator)?.let(ViaStitch::of)
    val field = if (whole.hasGrid && before?.hasGridOf(whole) == true) whole.onGridOf(vias) else whole
    val own = generator.members.toHashSet()
    val cells = StitchPlacer(this, field, via, pitch) { it.item.id in own }.cells().filterNot(field::isEmptyAt)
    val known = HashMap<Point, Via>()
    for (item in vias) known.getOrPut(field.cell(item.at)) { item }
    val new = cells.map { cell ->
        val same = known[cell]
        via.copy(
            id = same?.id ?: Uuid.random(random),
            at = field.place(cell),
            zoneLayers = same?.zoneLayers,
            isLocked = same?.isLocked == true,
        )
    }
    return board.withGenerator(field.addTo(generator), old, new)
}

private const val LEAST_PITCH = 2_000_000
private const val USUAL_DIAMETER = 600_000
private const val USUAL_DRILL = 300_000

private fun RuleBook.usualVia(random: Random): Via {
    val usual = facts.netClass(Nets.NONE).values
    val diameter = usual.viaDiameter?.takeIf { it > 0 } ?: USUAL_DIAMETER
    val drill = usual.viaDrill?.takeIf { it > 0 } ?: USUAL_DRILL
    return Via(Uuid.random(random), Point.ZERO, PadStack(PadShape(size = Point(diameter, diameter)), Drill(Point(drill, drill))))
}

/**
 * The board with all that [generator], one that is on it, makes, made anew: for the board and the rules as they are now.
 * What an edit of tracks has made stays as it is.
 */
fun RuleBook.regenerated(generator: Generator, random: Random = Random.Default): Board {
    ViaStack.of(generator)?.let { return withViaStack(it, generator, random = random) }
    ViaStitch.of(generator)?.let { return withViaStitch(it, generator, random) }
    return facts.board
}

/** The board with [generator] and what it makes now, [new], in the place of [old]. Items that stay the same keep their handles. */
internal fun Board.withGenerator(generator: Generator, old: List<BoardItem>, new: List<BoardItem>): Board {
    val kept = new.mapTo(HashSet()) { it.id }
    val whole = generator.copy(members = new.map { it.id })
    return edited {
        for (item in old) if (item.id !in kept) handles[item.id]?.let(::remove)
        for (item in new + whole) {
            val handle = handles[item.id]
            if (handle == null) {
                add(item)
            } else if (get(handle) != item) {
                set(handle, item)
            }
        }
    }
}

/** The microvias that go through more than one layer and are in no group, so that stacks can take their places. */
fun Board.viasForStacks(): List<Via> {
    val grouped = HashSet<Uuid>()
    items.forEach { _, item ->
        if (item is Group) grouped += item.members
        if (item is Generator) grouped += item.members
    }
    val layers = (layers.enabled and LayerSet.ALL_COPPER).copperStack()
    return all<Via>().filter {
        it.kind == Via.Kind.MICRO && it.id !in grouped && layers.indexOf(it.last) - layers.indexOf(it.first) > 1
    }
}

/** The board with a stack as [pattern] says in the place of each of [vias], which has the layers, place and size of the via. */
fun RuleBook.withStacksFor(vias: List<Via>, pattern: ViaStack, random: Random = Random.Default): Board = vias.fold(this) { book, via ->
    val stack = pattern.copy(
        at = via.at,
        first = via.first,
        last = via.last,
        isStaggered = false,
        places = emptyList(),
        isFilled = true,
        diameter = via.width(via.first),
        drill = via.drill,
    )
    val board = book.facts.board
    val bare = book.after(board.edited { board.handles[via.id]?.let(::remove) })
    book.after(bare.withViaStack(stack, newGenerator(ViaStack.TYPE, ViaStack.NAME, random), via.net, random))
}.facts.board

/** A generator that has made nothing yet. */
fun newGenerator(type: String, name: String, random: Random = Random.Default): Generator =
    Generator(Uuid.random(random), type, name, Layer.FRONT_COPPER, emptyMap())
