package dittotrace.board.channels

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.ItemKey
import dittotrace.board.Net
import dittotrace.board.NetItem
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.RepeatOptions
import dittotrace.board.RuleArea
import dittotrace.board.Track
import dittotrace.board.TurnOver
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.find
import dittotrace.board.flipped
import dittotrace.board.members
import dittotrace.board.moved
import dittotrace.board.onNet
import dittotrace.board.renewed
import dittotrace.board.rotated
import dittotrace.board.uniqueZoneName
import dittotrace.board.view.FootprintForm
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.withMembers
import dittotrace.drawing.isPickedBy
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.Polyline
import dittotrace.geometry.collides
import dittotrace.geometry.rotated
import dittotrace.model.LayerSet
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.compareNatural
import dittotrace.model.containsAll
import kotlin.random.Random

/** Where copies go: turned by [turn] around the origin and then moved by [shift]. */
internal class Way(val turn: Angle, val shift: Point) {
    fun of(line: Polyline): Polyline = line.rotated(turn).moved(shift)

    fun of(item: BoardItem): BoardItem = (if (turn.isZero) item else item.rotated(Point.ZERO, turn)).moved(shift)

    companion object {
        /** From [reference] to [target] by the footprint [anchor], or by the middles of the outlines. */
        fun between(reference: Channel, target: Channel, pairs: Map<Int, Int>, anchor: Uuid?): Way {
            val (from, to) = anchorPair(reference, pairs, anchor)
                ?: return Way(Angle.ZERO, target.outline.box.center - reference.outline.box.center)
            val own = reference.on.footprint(from)
            val other = target.on.footprint(to)
            val turn = other.transform.rotation - own.transform.rotation
            return Way(turn, other.at - own.at.rotated(Point.ZERO, turn))
        }

        /** The footprint [anchor] and the one paired with it, or the first pair where it is not among them. Null without an anchor. */
        fun anchorPair(reference: Channel, pairs: Map<Int, Int>, anchor: Uuid?): Pair<Int, Int>? {
            if (anchor == null || pairs.isEmpty()) return null
            val from = pairs.keys.find { reference.on.footprint(it).id == anchor } ?: first(reference, pairs.keys)
            return from to pairs.getValue(from)
        }

        /** The footprint with the lowest reference. */
        fun first(channel: Channel, parts: Collection<Int>): Int = parts.sortedWith { a, b ->
            val one = channel.on.footprint(a)
            val two = channel.on.footprint(b)
            compareNatural(one.reference, two.reference).takeIf { it != 0 } ?: compareValuesBy(one, two, { it.at }, { it.id })
        }.first()
    }
}

/**
 * Copies the layout of channels into the board that is being edited. What is in a channel is always asked of the board as it was
 * before, so that copies for several channels do not get in the way of each other.
 */
internal class LayoutCopying(private val on: ChannelBoard, private val random: Random) {
    private val items = on.board.items.edit()
    private val nets = on.board.nets
    private val groups = Grouping(on, items)
    private val removed = HashSet<Int>()
    private val placed = HashSet<Int>()
    private val added = ArrayList<Pair<Box, PlacedItem>>()
    private val zoneNames: HashSet<String> by lazy { on.board.all<Zone>().mapTo(HashSet()) { it.name } }

    /** What one copy put in place or changed, and what it took away. */
    class Copy(val made: Set<Int>, val changed: Set<Uuid>)

    fun add(item: BoardItem): Int = items.add(item)

    fun change(handle: Int, by: (BoardItem) -> BoardItem) = items.set(handle, by(items[handle]))

    fun put(handles: Collection<Int>, group: Int) = handles.forEach { groups.put(items[it].id, group) }

    /** Takes what the ids name out of their groups, and drops groups that have less than two items left. */
    fun takeOut(ids: Collection<Uuid>) = groups.takeOut(ids)

    fun board(): Board {
        groups.finish(removed)
        return on.board.copy(items = items.table())
    }

    /** Lays out [target] like [reference]. */
    fun copy(reference: Channel, target: Channel, pairs: Map<Int, Int>, options: RepeatOptions): Copy {
        val job = Job(reference, target, pairs, options)
        if (options.placement) job.place()
        if (options.routing) job.route()
        if (options.otherItems) job.draw()
        job.finish()
        return Copy(job.made, job.changed)
    }

    fun remove(handle: Int) {
        if (removed.add(handle)) items.remove(handle)
    }

    private inner class Job(val reference: Channel, val target: Channel, val pairs: Map<Int, Int>, val options: RepeatOptions) {
        val made = LinkedHashSet<Int>()
        val changed = LinkedHashSet<Uuid>()
        private val from = reference.on
        private val isWithin = from === on
        private val way = Way.between(reference, target, pairs, options.anchor)
        private val outline = way.of(reference.outline)
        private val isBlock = !reference.takesInside

        /** The copy of each item, for the groups that are copied with all that is in them. */
        private val copies = HashMap<Uuid, Int>()
        private val netOf = HashMap<Int, Int>().also { map ->
            for ((own, other) in pairs) {
                val numbers = HashMap<String, Int>()
                on.footprint(other).pads.forEach { if (it.number !in numbers) numbers[it.number] = it.net }
                for (pad in from.footprint(own).pads) {
                    val net = numbers[pad.number]
                    if (pad.net != Nets.NONE && net != null && pad.net !in map) map[pad.net] = net
                }
            }
        }
        private val referenceNets = from.nets(pairs.keys)
        private val targetNets = on.nets(pairs.values)

        private fun newNet(net: Int): Int = netOf[net] ?: when {
            pairs.isEmpty() -> Nets.NONE
            isWithin -> net
            else -> from.board.nets.name(net).takeUnless(::isAutomaticNet)?.let(nets::find) ?: Nets.NONE
        }

        private fun BoardItem.isKept() = isLocked && !options.lockedItems

        private fun isOnBoth(item: BoardItem) = reference.layers.intersects(item.layers) && target.layers.intersects(item.layers)

        private fun isReference(handle: Int) = isWithin && reference.chosen?.contains(handle) == true

        /** Whether the footprint [own] is one that the reference is about. */
        private fun isInReference(own: Int) = reference.chosen != null || reference.linkedGroup != null ||
            from.placed(own)?.isPickedBy(reference.outline, whole = false) == true

        fun place() {
            for ((own, other) in pairs) {
                val source = from.footprint(own)
                val old = items[other] as Footprint
                val isOnLayers = source.layer in reference.layers && source.layer in target.layers
                if (!isOnLayers || old.isKept() || !isInReference(own)) continue
                val new = old.laidOutLike(way.of(source) as Footprint, on.board.layers.copperCount)
                items[other] = new
                placed += other
                note(FootprintItem(ItemKey(other), new, FootprintForm(new, on.facts.view.texts)))
                changed += old.id
                made += other
                copies[source.id] = other
            }
        }

        fun route() {
            for (handle in wiringToRemove()) {
                changed += on.board.items[handle].id
                remove(handle)
            }
            for (handle in reference.routing(referenceNets)) {
                val item = from.board.items[handle] as NetItem
                val isMeant = !(options.onlyConnectedRouting || !isBlock) || item.net in referenceNets
                if (item.isKept() || !isMeant || !isOnBoth(item)) continue
                val copy = copied(item)
                val shape = placedItem(copy)
                if (shape != null && !shape.isPickedBy(outline, whole = true) && touchesOther(shape)) continue
                put(item.id, copy, shape)
            }
            copyGenerators()
        }

        private fun Channel.routing(nets: Set<Int>) = if (isBlock) wiring() else wiring(nets, options.onlyConnectedRouting)

        private fun wiringToRemove(): List<Int> {
            val own = target.group?.let { group -> ownNets(on.contents(group)) }
            return target.routing(targetNets).filter { handle ->
                val item = on.board.items[handle] as NetItem
                val isLoose = target.group == null || target.group in on.groupsAround(handle) ||
                    (on.holder(handle) == null && !item.isLocked && item.net != Nets.NONE && item.net in own.orEmpty())
                val isMeant = !(options.onlyConnectedRouting || !isBlock) || item.net in targetNets
                handle !in removed && !isReference(handle) && isLoose && isMeant && !item.isKept() && target.layers.intersects(item.layers)
            }
        }

        /** The nets of the target, given what is in its group. For parts that were found by their nets, only those that are theirs. */
        private fun ownNets(members: Set<Int>): Set<Int> {
            val all = on.nets(target.parts) + members.mapNotNull { (on.board.items[it] as? NetItem)?.net }
            val isStrict = (reference.chosen != null && !isBlock) || target.linkedGroup != null
            return if (isStrict) all.filterTo(HashSet()) { on.isOwnNet(it, target.parts) } else all
        }

        private fun copyGenerators() {
            val sources = reference.generators()
            for (handle in target.generators()) {
                val item = on.board.items[handle]
                if (item.isKept() || (isWithin && handle in sources)) continue
                changed += item.id
                on.board.withMembers(listOf(item.id)).forEach(::remove)
            }
            for (handle in sources) {
                val item = from.board.items[handle] as Generator
                if (item.isKept()) continue
                val ids = HashMap<Uuid, Uuid>()
                fun renewed(id: Uuid) = ids.getOrPut(id) { Uuid.random(random) }
                for (member in from.board.withMembers(listOf(item.id))) {
                    val old = from.board.items[member]
                    val copy = withNewNet(way.of(old.renewed(::renewed)))
                    val added = add(copy)
                    placedItem(copy, added)?.let(::note)
                    if (old === item) {
                        made += added
                        copies[item.id] = added
                    }
                }
            }
        }

        fun draw() {
            for (handle in target.others()) {
                val item = on.board.items[handle]
                val isGone = handle in removed || isReference(handle)
                if (isGone || item.isKept() || !fits(item, target.layers)) continue
                changed += item.id
                if (item is Zone) zoneNames -= item.name
                remove(handle)
            }
            copyOthers()
        }

        /** Whether [item] can be on [layers], a zone with all of its own. A whole block is taken as it is. */
        private fun fits(item: BoardItem, layers: LayerSet) = when {
            isBlock && target.group != null -> true
            item is Zone -> layers.containsAll(item.layers)
            else -> layers.intersects(item.layers)
        }

        private fun copyOthers() {
            for (handle in reference.others()) {
                val item = from.board.items[handle]
                if (item.isKept() || !fits(item, reference.layers) || !fits(item, target.layers)) continue
                val copy = copied(item)
                put(
                    item.id,
                    if (copy is Zone) copy.copy(name = uniqueZoneName(copy.name, zoneNames::contains).also(zoneNames::add)) else copy,
                )
            }
        }

        fun finish() {
            val area = target.area
            if (area != null) {
                val zone = items[area] as Zone
                items[area] = zone.copy(outline = Polygon(outline))
                changed += zone.id
                made += area
                reference.area?.let { copies[from.board.items[it].id] = area }
            }
            if (target.rule?.source !is RuleArea.PlacementSource.OfGroup && target.group == null && !options.groupsItems) copyGroups()
        }

        /** Makes the groups again of which every item was copied. */
        private fun copyGroups() {
            val sources = copies.keys.mapNotNull { id -> from.board.handles[id] }
            val known = HashMap<Int, Int?>()
            fun copyOf(group: Int): Int? = known.getOrPut(group) {
                known[group] = null
                val item = from.board.items[group] as Group
                val members = item.members.map { id ->
                    copies[id] ?: from.board.handles[id]?.takeIf { from.board.items[it] is Group }?.let(::copyOf) ?: return@getOrPut null
                }
                add(item.copy(id = Uuid.random(random), members = emptyList())).also { put(members, it) }
            }
            sources.flatMap { from.groupsAround(it) }.distinct().forEach(::copyOf)
        }

        private fun copied(item: BoardItem): BoardItem {
            val ids = HashMap<Uuid, Uuid>()
            return withNewNet(way.of(item.renewed { ids.getOrPut(it) { Uuid.random(random) } }))
        }

        private fun withNewNet(item: BoardItem): BoardItem = when (item) {
            is NetItem -> item.onNet(newNet(item.net))
            is Generator -> item.withNets { name -> from.board.nets.find(name)?.let { nets.name(newNet(it)) } ?: name }
            else -> item
        }

        private fun put(source: Uuid, copy: BoardItem, shape: PlacedItem? = null) {
            val handle = add(copy)
            shape?.let(::note)
            made += handle
            copies[source] = handle
        }

        private fun placedItem(item: BoardItem, handle: Int = NOT_ADDED): PlacedItem? = when (item) {
            is Track -> TrackItem(ItemKey(handle), item)
            is Via -> ViaItem(ItemKey(handle), item)
            else -> null
        }

        private fun note(item: PlacedItem) {
            added += item.box to item
        }

        private fun PlacedItem.touches(other: PlacedItem): Boolean {
            if (other.net == net || other.item is Zone || !box.intersects(other.box)) return false
            return (layers and other.layers and LayerSet.ALL_COPPER).any { layer ->
                shape(layer)?.let { other.shape(layer)?.collides(it) } == true
            }
        }

        /** Whether the copper of [copy] would touch some of another net, which keeps copies that leave the outline from being made. */
        private fun touchesOther(copy: PlacedItem): Boolean {
            var isTouched = false
            for (layer in copy.layers.copper) {
                on.facts.view.forEach(layer, copy.box) { other ->
                    val handle = other.key.handle
                    val isWire = other is TrackItem || other is ViaItem || other is PadItem
                    val isThere = handle !in removed && handle !in placed
                    isTouched = isTouched || (isWire && isThere && copy.touches(other))
                }
            }
            return isTouched || added.any { (box, other) ->
                box.intersects(copy.box) && if (other is FootprintItem) other.pads.any { copy.touches(it) } else copy.touches(other)
            }
        }
    }

    private companion object {
        const val NOT_ADDED = -1
    }
}

/** Whether a net got its name from a pin that happens to be on it, so that the name says nothing about what the net is. */
internal fun isAutomaticNet(name: String): Boolean = name.startsWith("Net-(") || name.startsWith("unconnected-")

/** The [items] of a board that change their groups. */
private class Grouping(private val on: ChannelBoard, private val items: Table.Editor<BoardItem>) {
    private val members = HashMap<Int, LinkedHashSet<Uuid>>()
    private val holders = HashMap<Uuid, Int?>()

    private fun membersOf(group: Int) = members.getOrPut(group) { LinkedHashSet(items[group].members) }

    private fun holder(id: Uuid): Int? = if (id in holders) holders[id] else on.board.handles[id]?.let(on::holder)

    /** Whether the item is in [group] or in one inside of it. */
    private fun isWithin(id: Uuid, group: Int): Boolean = generateSequence(holder(id)) { holder(items[it].id) }.any { it == group }

    fun put(id: Uuid, group: Int) {
        if (isWithin(id, group)) return
        val old = holder(id)
        if (old != null && items[old] is Generator) return
        if (old != null) membersOf(old) -= id
        membersOf(group) += id
        holders[id] = group
    }

    fun takeOut(ids: Collection<Uuid>) {
        for (id in ids) {
            val old = holder(id)?.takeIf { items[it] is Group } ?: continue
            membersOf(old) -= id
            holders[id] = null
            if (membersOf(old).size >= 2) continue
            membersOf(old).forEach { holders[it] = null }
            membersOf(old).clear()
        }
    }

    /** Writes the groups. What was [removed] is no longer in them, and those that are empty go. */
    fun finish(removed: Set<Int>) {
        for (handle in removed) {
            val id = on.board.items[handle].id
            holder(id)?.takeIf { it !in removed }?.let { membersOf(it) -= id }
        }
        val empty = members.filterValues { it.isEmpty() }.keys.toMutableList()
        while (empty.isNotEmpty()) {
            val handle = empty.removeLast()
            val id = items[handle].id
            holder(id)?.let { outer -> if (membersOf(outer).remove(id) && membersOf(outer).isEmpty()) empty += outer }
            items.remove(handle)
            members.remove(handle)
        }
        for ((handle, ids) in members) {
            when (val item = items[handle]) {
                is Group -> items[handle] = item.copy(members = ids.toList())
                is Generator -> items[handle] = item.copy(members = ids.toList())
                else -> Unit
            }
        }
    }
}

/**
 * This footprint in the place of [other], on the same side, and with its texts, models and the finish of its pads. What the texts
 * say, and the nets, stay.
 */
internal fun Footprint.laidOutLike(other: Footprint, copperLayers: Int): Footprint {
    val turned = if (isOnBack == other.isOnBack) this else flipped(at, TurnOver(Flip.TOP_BOTTOM, copperLayers))
    val texts = other.drawings.filterIsInstance<BoardText>()
    val textOf = HashMap<Uuid, BoardText>()
    for (text in texts) {
        val free = turned.drawings.filter { it is BoardText && it.id !in textOf && it.content.text == text.content.text }
        val own = free.find { it.layers == text.layers } ?: free.lastOrNull() ?: continue
        textOf[own.id] = text
    }
    val padsLeft = other.pads.groupByTo(HashMap()) { it.number }
    return turned.copy(
        layer = other.layer,
        transform = other.transform,
        fields = turned.fields.map { own ->
            other.fields.find { it.name == own.name }?.let { own.copy(text = own.text.laidOutLike(it.text), isVisible = it.isVisible) }
                ?: own
        },
        drawings = turned.drawings.map { own -> textOf[own.id]?.let { (own as BoardText).laidOutLike(it) } ?: own },
        models = other.models,
        pads = turned.pads.map { own -> padsLeft[own.number]?.removeFirstOrNull()?.let(own::finishedLike) ?: own },
    )
}

private fun BoardText.laidOutLike(other: BoardText): BoardText = other.copy(
    id = id,
    content = other.content.copy(text = content.text),
    isLocked = isLocked,
    properties = properties,
    drawn = other.drawn.takeIf { content.text == other.content.text },
)

/** This pad with the shape and the margins of [other]. */
private fun Pad.finishedLike(other: Pad): Pad {
    val finished = copy(
        stack = other.stack,
        layers = other.layers,
        kind = other.kind,
        role = other.role,
        angle = other.angle,
        clearance = other.clearance,
        maskMargin = other.maskMargin,
        pasteMargin = other.pasteMargin,
        pasteMarginRatio = other.pasteMarginRatio,
        isHullInZones = other.isHullInZones,
        teardrops = other.teardrops,
    )
    return if (finished.canHaveNumber) finished else finished.copy(number = "")
}
