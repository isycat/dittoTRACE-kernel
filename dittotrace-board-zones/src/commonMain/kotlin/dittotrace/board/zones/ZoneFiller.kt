package dittotrace.board.zones

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneFill
import dittotrace.board.ZoneStyle
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.connectivity.Node
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.contentHash
import dittotrace.geometry.intersect
import dittotrace.geometry.outline
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.work.Progress
import dittotrace.work.Stages
import dittotrace.work.StopSign
import dittotrace.work.forEachInParallel
import dittotrace.work.mapInParallel

private typealias Place = Pair<ZoneItem, Layer>

/** Fills the zones of a board: finds the copper, or the ink, that is left between what they keep off. */
class ZoneFiller(private val book: RuleBook, private val stop: StopSign = StopSign.NEVER, private val progress: Progress = Progress.NONE) {
    private val board: Board = book.facts.board

    /** The board with all of its own zones filled, or those that are [wanted]; the zones of footprints are left as they are. */
    fun fill(wanted: (ZoneItem) -> Boolean = { true }): Result {
        val holes = ArrayList<PlacedItem>()
        book.facts.view.forEach { item -> if ((item is PadItem && item.hole != null) || item is ViaItem) holes += item }
        val all = book.facts.zones
        val connectivity = book.facts.connectivity.value
        val rings = ZoneRings.of(board, connectivity, holes, all.filter { it.parent == null })
        val zones = all.filter { it.parent == null && !it.isRuleArea && it.hasArea && wanted(it) }
        val frame = ZoneFrame(book, rings, zones.toSet())
        return Run(frame, zones, holes, connectivity).result()
    }

    /** The board without the pieces of fills on [nets] that joined something before the last edit and now join nothing. */
    internal fun withoutIslands(nets: Set<Int>): Board {
        val holes = ArrayList<PlacedItem>()
        book.facts.view.forEach { item -> if ((item is PadItem && item.hole != null) || item is ViaItem) holes += item }
        val connectivity = book.facts.connectivity.value
        val zones = book.facts.zones.filter { it.parent == null && !it.isRuleArea && it.net in nets && it.item.isFilled }
        val rings = ZoneRings.of(board, connectivity, holes, book.facts.zones.filter { it.parent == null })
        return Run(ZoneFrame(book, rings, emptySet()), zones, holes, connectivity).trimmed()
    }

    /** The filled [board]. The fills [settled] where zones that make room for each other came to rest. */
    class Result(val board: Board, val settled: Boolean)

    private inner class Run(
        private val frame: ZoneFrame,
        private val zones: List<ZoneItem>,
        private val holes: List<PlacedItem>,
        private var connectivity: Connectivity,
    ) {
        private val places: List<Place> = zones.flatMap { zone -> zone.layers.map { zone to it } }
        private val fills = HashMap<Place, PolygonSet>()
        private val islands = HashMap<Place, Set<Int>>()
        private val zoneFills = HashMap<Place, ZoneFill>()
        private val pours = HashMap<Place, Pour>()
        private val fits = HashMap<Place, Fitted>()
        private val stages = Stages(progress, WEIGHTS)

        fun result(): Result {
            for (zone in frame.zones) if (zone !in zones) for ((layer, fill) in zone.item.fills) fills[zone to layer] = fill.polygons
            pourAll()
            val lonely = HashSet<Place>()
            val changed = removeIslands(places, lonely)
            for (zone in zones) if (!zone.isTeardrop) addOverlaps(zone, changed)
            val settled = refit(changed, lonely)
            removeOutside()
            return Result(filledBoard(withRings = true), settled).also { stages.end() }
        }

        /** The board with its zones as they are filled, but for the pieces that join nothing. */
        fun trimmed(): Board {
            for (zone in frame.zones) for ((layer, fill) in zone.item.fills) fills[zone to layer] = fill.polygons
            removeIslands(places.filter { it in fills })
            return filledBoard(withRings = true)
        }

        /** Where to fill, with what holds up the most first, so that no thread is left with a long chain at the end. */
        private fun inOrder(before: Map<ZoneItem, List<ZoneItem>>): List<Place> {
            val weights = HashMap<Place, Int>()
            val after = HashMap<ZoneItem, MutableList<ZoneItem>>()
            for ((zone, others) in before) for (other in others) after.getOrPut(other) { ArrayList() } += zone
            val counts = mapInParallel(places.size) { i ->
                var items = 0
                frame.facts.view.forEach(places[i].second, places[i].first.box) { items++ }
                items
            }
            val own = places.indices.associate { places[it] to counts[it] }
            fun weight(place: Place): Int = weights.getOrPut(place) {
                val (zone, layer) = place
                own.getValue(place) + (after[zone]?.maxOf { if (layer in it.layers) weight(it to layer) else 0 } ?: 0)
            }
            return places.sortedByDescending(::weight)
        }

        /** Fills each zone after those that it keeps off, on each layer for itself. */
        private fun pourAll() {
            val before = zones.associateWith { zone -> zones.filter { it !== zone && frame.hasToAvoid(zone, it) } }
            val order = inOrder(before)
            val numbers = order.withIndex().associate { (i, place) -> place to i }
            // Each fill has two steps: what takes long needs no other zones for the most part, so it does not wait for them.
            val needs = order.flatMapIndexed { i, (zone, layer) ->
                val (drops, others) = before.getValue(zone).filter { it to layer in numbers }.partition { it.isTeardrop }
                fun endOf(zone: ZoneItem) = 2 * numbers.getValue(zone to layer) + 1
                listOf(
                    IntArray(drops.size) { endOf(drops[it]) },
                    IntArray(others.size + 1) { if (it == 0) 2 * i else endOf(others[it - 1]) },
                )
            }
            val others = fills.toMap()
            stages.begin(POURING, needs.size)
            val steps = mapInParallel(needs.size, needs, { Pourer(frame, stop) }) { pourer, i, done: (Int) -> Step ->
                val filled: Fills = { place -> numbers[place]?.let { (done(2 * it + 1) as Pour).fill } ?: others[place] }
                val (zone, layer) = order[i / 2]
                val step = if (i % 2 == 0) pourer.start(zone, layer, filled) else pourer.finish(done(i - 1), filled)
                step.also { stages.step() }
            }
            for (i in order.indices) {
                val pour = steps[2 * i + 1] as Pour
                pours[pour.zone to pour.layer] = pour
                fills[pour.zone to pour.layer] = pour.fill
            }
        }

        /** Takes away the pieces at [places] that are joined to nothing, and gives where some were; fills [lonely] with where all are. */
        private fun removeIslands(
            places: Collection<Place>,
            lonely: MutableSet<Place>? = null,
            isLonely: (Place) -> Boolean = { false },
        ): MutableSet<Place> {
            val checked = places.filter { (zone, _) -> zone.item.style.mode != ZoneStyle.Mode.THIEVING && !zone.isTeardrop }
            connectivity = connectivity.after(filledBoard(withRings = false))
            val isolated = checked.associateWith { place -> isolated(place) }
            val changed = LinkedHashSet<Place>()
            for ((_, ofZone) in checked.groupBy { it.first }) {
                val whole = ofZone.filter { isolated.getValue(it).size == fills.getValue(it).outlineCount }
                lonely?.addAll(whole)
                if (lonely != null && whole.size == ofZone.size) continue
                for (place in ofZone) if (!(place in whole && isLonely(place)) && remove(place, isolated.getValue(place))) changed += place
            }
            return changed
        }

        private fun isolated(place: Place): List<Int> {
            val (zone, layer) = place
            val count = fills.getValue(place).outlineCount
            if (!layer.isCopper || count == 0) return emptyList()
            val found = ArrayList<Int>()
            var isKnown = false
            for (cluster in connectivity.wiring(zone.net).clusters) {
                for (node in cluster.nodes) {
                    if (node !is Node.Island || node.key != zone.key || node.layer != layer) continue
                    isKnown = true
                    if (cluster.isOrphaned) found += node.number
                }
            }
            return if (isKnown) found.sorted() else List(count) { it }
        }

        private fun remove(place: Place, isolated: List<Int>): Boolean {
            val style = place.first.item.style
            val fill = fills.getValue(place)
            val removed = isolated.filterTo(HashSet()) {
                style.islands == ZoneStyle.Islands.REMOVE ||
                    (style.islands == ZoneStyle.Islands.REMOVE_SMALL && fill.outline(it).area < style.minIslandArea)
            }
            keepOnly(place, isolated.toSet(), removed)
            return removed.isNotEmpty()
        }

        private fun keepOnly(place: Place, isolated: Set<Int>, removed: Set<Int>) {
            val fill = fills.getValue(place)
            val kept = (0 until fill.outlineCount).filter { it !in removed }
            islands[place] = kept.indices.filterTo(HashSet()) { kept[it] in isolated }
            if (removed.isNotEmpty()) fills[place] = PolygonSet(kept.mapTo(ArrayList()) { fill.polygons[it] })
        }

        /** Adds where [zone] and one of its net that goes first both have copper. */
        private fun addOverlaps(zone: ZoneItem, changed: MutableSet<Place>) {
            for (other in frame.zones) {
                val goesFirst = other.net == zone.net && !other.isRuleArea && !other.isTeardrop && other.item.priority > zone.item.priority
                if (!goesFirst || !other.box.intersects(zone.box)) continue
                for (layer in zone.layers and other.layers) {
                    if (layer.isCopper && !fills[zone to layer].isNullOrEmpty() &&
                        !fills[other to layer].isNullOrEmpty()
                    ) {
                        changed += zone to layer
                    }
                }
            }
        }

        private fun PolygonSet?.isNullOrEmpty() = this == null || isEmpty()

        /** Fits fills to those that changed, again and again until none does. Whether that came to an end. */
        private fun refit(first: Set<Place>, lonely: Set<Place>): Boolean {
            var changed = first
            repeat(MOST_PASSES) { pass ->
                val affected = LinkedHashSet<Place>()
                for ((zone, layer) in changed) {
                    for (other in zones) {
                        if (layer in other.layers && !other.isTeardrop && isAffected(other, zone)) affected += other to layer
                    }
                }
                if (affected.isEmpty()) return true
                // The largest go first, so that no thread is left with one at the end.
                val order = affected.sortedByDescending { fills.getValue(it).cornerCount }
                val old = order.map { fills.getValue(it).contentHash() }
                val before = fills.toMap()
                stages.begin(FITTING + pass, order.size)
                val fitted = mapInParallel(order.size, { Pourer(frame, stop) }) { pourer, i ->
                    pourer.refit(pours.getValue(order[i]), before, fits[order[i]]).also { stages.step() }
                }
                order.forEachIndexed { i, place ->
                    fits[place] = fitted[i]
                    fills[place] = fitted[i].fill
                }
                removeIslands(order, isLonely = { it in lonely })
                changed = order.filterIndexedTo(LinkedHashSet()) { i, place -> fills.getValue(place).contentHash() != old[i] }
                if (changed.isEmpty()) return true
            }
            return false
        }

        private fun isAffected(zone: ZoneItem, changed: ZoneItem): Boolean = when {
            zone === changed -> true
            zone.net == changed.net -> zone.box.intersects(changed.box.inflated(frame.widest))
            else -> changed.isBefore(zone) && frame.hasToAvoid(zone, changed)
        }

        /** Takes away pieces that are more than half outside the board. */
        private fun removeOutside() {
            val checked = places.filter { (zone, layer) -> layer.isCopper && frame.canLeaveBoard(zone) }
            val removed = arrayOfNulls<Set<Int>>(checked.size)
            forEachInParallel(checked.size) { i ->
                val leastArea = checked[i].first.item.style.minWidth.toDouble().let { it * it * 3 }
                val fill = fills.getValue(checked[i])
                removed[i] = fill.polygons.indices.filterTo(HashSet()) { number ->
                    val piece = fill.outline(number)
                    val area = piece.area
                    area >= leastArea && isOutside(PolygonSet(piece.copy()), area)
                }
            }
            checked.forEachIndexed { i, place ->
                removed[i]?.takeIf { it.isNotEmpty() }?.let { keepOnly(place, islands[place].orEmpty(), it) }
            }
        }

        private fun isOutside(piece: PolygonSet, area: Double): Boolean {
            val box = piece.box
            val inBoard = PolygonSet(box).also { it.intersect(frame.area) }.area
            if (box.width.toDouble() * box.height - inBoard < area / 2) return false
            return inBoard < area / 2 || piece.also { it.intersect(frame.area) }.area < area / 2
        }

        private fun filledBoard(withRings: Boolean): Board {
            val edited = HashMap<Int, BoardItem>()
            for (zone in zones) {
                val ofLayers = zone.layers.associateWith { layer ->
                    val fill = fills.getValue(zone to layer)
                    val alone = if (zone.net == 0) fill.polygons.indices.toSet() else islands[zone to layer].orEmpty()
                    val known = zoneFills[zone to layer]
                    (known?.next(fill, alone) ?: ZoneFill(fill, alone)).also { zoneFills[zone to layer] = it }
                }
                edited[zone.key.handle] = zone.item.copy(fills = ofLayers, isFilled = true)
            }
            val joined = if (withRings) frame.rings.reached(holes, ::fillsOf) else frame.rings.joined
            setRings(edited, joined)
            return board.edited { for ((handle, item) in edited) set(handle, item) }
        }

        private fun fillsOf(net: Int, layer: Layer): List<PolygonSet> = ofNets[net to layer].orEmpty()

        private val ofNets: Map<Pair<Int, Layer>, List<PolygonSet>> by lazy {
            val found = HashMap<Pair<Int, Layer>, MutableList<PolygonSet>>()
            for ((place, fill) in fills) {
                val (zone, layer) = place
                if (zone.parent == null && fill.isNotEmpty()) found.getOrPut(zone.net to layer) { ArrayList() } += fill
            }
            found
        }

        private fun setRings(edited: MutableMap<Int, BoardItem>, joined: Map<ItemKey, LayerSet>) {
            for ((handle, ofItem) in holes.groupBy { it.key.handle }) {
                val item = board.items[handle]
                if (item is Via) {
                    val layers = joined.getValue(ofItem.single().key)
                    if (item.zoneLayers != layers) edited[handle] = item.copy(zoneLayers = layers)
                } else if (item is Footprint) {
                    val pads = item.pads.mapIndexed { i, pad ->
                        val layers = joined[ItemKey(handle, ItemKey.Part.PAD, i)]
                        if (layers == null || layers == pad.zoneLayers) pad else pad.copy(zoneLayers = layers)
                    }
                    if (pads.indices.any { pads[it] !== item.pads[it] }) edited[handle] = item.copy(pads = pads)
                }
            }
        }
    }

    private companion object {
        const val MOST_PASSES = 8

        // The stages of a fill, and how long they take next to each other. Of the passes that fit fills to others few are needed.
        const val POURING = 0
        const val FITTING = 1
        val WEIGHTS = listOf(80, 10, 3, 2, 1, 1, 1, 1, 1)
    }
}
