package dittotrace.autorouting

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** What a search is for: the ways that may be started from, where they may end, and what they may use. */
internal class Errand(
    val net: Int,
    val sizes: SizeClass,
    val window: Window,
    /** Where the way can start, and where it can end, for each layer. */
    val ends: Pair<List<Runs>, List<Runs>>,
    val own: OwnWork,
    val pressure: Pressure,
    /** Where it is best to start, for each layer. All other places to start at cost as much as a via. */
    val best: List<Runs>? = null,
    /** What the way may cost. One that is dearer is of no use, so it is not looked for. */
    val most: Int = Int.MAX_VALUE,
) {
    /** The same from the other end. */
    fun turned(): Errand = Errand(net, sizes, window, ends.second to ends.first, own, pressure, most = most)
}

/** What a net has got already: its vias, and those of its links that are on the maps, which are in nobody's way here. */
internal class OwnWork(val vias: List<Int>, val links: List<Link>)

/**
 * What searches note for each place. That is far more than all else takes, so searches of which only one is under way at a time share it. It
 * is kept from one to the next.
 */
internal class SearchMemory {
    // The state of each place in the window: the round it is of, how it was come to, and what that has cost. All is in one number, as
    // most of the time goes into waiting for memory.
    var states = LongArray(0)
        private set
    var viaRounds = IntArray(0)
        private set
    var viaIsThere = BooleanArray(0)
        private set

    // The round in which a via was tried at each place. The first one leads to all layers, so no later one can be cheaper.
    var triedRounds = IntArray(0)
        private set

    // The round, whether the way may end at the place, and how often links of the net itself are on the maps there; those for vias come
    // after the last layer.
    var marks = IntArray(0)
        private set
    private var round = 0

    /** What the net itself has beside each place. */
    val company = OwnCompany()

    /** The number of a new round, for a window with so many places in the [plane] of each of its [layers]. */
    fun nextRound(plane: Int, layers: Int): Int {
        if (plane * layers > states.size) {
            // The old ones are let go of first, so that there is never room for both.
            states = LongArray(0)
            marks = IntArray(0)
            states = LongArray(plane * layers)
            marks = IntArray(plane * (layers + 1))
            viaRounds = IntArray(plane)
            viaIsThere = BooleanArray(plane)
            triedRounds = IntArray(plane)
            round = 0
        }
        if (++round == MOST_ROUNDS) startOver()
        return round
    }

    /** Forgets all rounds before, as their numbers will be used again. */
    private fun startOver() {
        states.fill(0)
        marks.fill(0)
        viaRounds.fill(0)
        triedRounds.fill(0)
        round = 1
    }

    private companion object {
        /** As many rounds as there is room for in marks. */
        const val MOST_ROUNDS = 1 shl (Int.SIZE_BITS - PathSearch.MARK_BITS)
    }
}

/** Finds the cheapest way from one part of a net to another. One thread uses it at a time. */
internal class PathSearch(
    private val ground: Ground,
    private val costs: Costs,
    private val company: Company,
    private val memory: SearchMemory,
) {
    private val lattice = ground.lattice
    private val layers = lattice.layers

    // Those of the memory, for the errand under way.
    private var states = NOTHING.states
    private var viaRounds = NOTHING.viaRounds
    private var viaIsThere = NOTHING.viaIsThere
    private var triedRounds = NOTHING.triedRounds
    private var marks = NOTHING.marks
    private var round = 0

    private val queue = BucketQueue()

    // The ways to the next places, clockwise from straight up: the odd ones are the diagonals.
    private val stepX = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
    private val stepY = intArrayOf(-1, -1, 0, 1, 1, 1, 0, -1)

    /** What it costs to go on in a direction so many eighths of a turn from the last one. Sharper turns are not made. */
    private val turnCosts = intArrayOf(0, costs.eighthTurn, costs.quarterTurn, -1, -1, -1, costs.quarterTurn, costs.eighthTurn)

    // The errand under way.
    private var left = 0
    private var top = 0
    private var columns = 0
    private var rows = 0
    private var plane = 0
    private var net: Short = 0
    private var present = 0
    private var share = Pressure.WHOLE
    private var ahead = 0
    private var isHard = false
    private var goalLeft = 0
    private var goalTop = 0
    private var goalRight = 0
    private var goalBottom = 0

    /** For each layer whether the way can end there. On others it takes one more via at least. */
    private val isGoalLayer = BooleanArray(layers)

    // The area that the vias of the net itself are in, where it can change layers for nothing, and what is to be paid from there at least.
    private var ownLeft = 0
    private var ownTop = 0
    private var ownRight = 0
    private var ownBottom = 0
    private var fromOwn = 0
    private lateinit var trackMaps: Array<ShortArray>
    private lateinit var trackUse: Array<ShortArray>
    private lateinit var viaMap: ShortArray
    private lateinit var viaUse: ShortArray

    // The place that is gone on from: its layer, where it is in the window, and what it has cost to get there.
    private var layer = 0
    private var x = 0
    private var y = 0
    private var inPlane = 0
    private var cost = 0

    /** Whether the last search came to the edge of its window, so that there may be a way in a larger one. */
    var isAtEdge: Boolean = false
        private set

    /** Whether the last search left out ways that are dearer than its errand allows. */
    var isCutShort: Boolean = false
        private set
    private var most = Int.MAX_VALUE

    /** How many places the search has looked at. */
    private var visited = 0

    /** The places of the cheapest way, by layer and index in the lattice, from a source to a target; null where there is none. */
    fun find(errand: Errand): IntArray? {
        var end = search(errand, FIRST_LOOK)
        if (end == TOO_FAR) {
            // An end with no way out would only be noticed after a look at the whole window, but from that end it is at once.
            end = search(errand.turned(), LOOK_BACK)
            if (end != NONE) end = search(errand, Int.MAX_VALUE)
        }
        return (if (end < 0) null else trace(end)).also { letGo() }
    }

    /** Another search may make the memory anew, and the old one is not to be kept by this one then. */
    private fun letGo() {
        states = NOTHING.states
        viaRounds = NOTHING.viaRounds
        viaIsThere = NOTHING.viaIsThere
        triedRounds = NOTHING.triedRounds
        marks = NOTHING.marks
    }

    /** The place where the way ends, [NONE], or [TOO_FAR] where more than [most] places would have to be looked at. */
    private fun search(errand: Errand, most: Int): Int {
        prepare(errand)
        if (!markGoals(errand)) return NONE
        boundOwnVias(errand)
        return if (start(errand)) run(most) else NONE
    }

    private fun prepare(errand: Errand) {
        val window = errand.window
        left = window.left
        top = window.top
        columns = window.width
        rows = window.height
        plane = columns * rows
        round = memory.nextRound(plane, layers)
        states = memory.states
        viaRounds = memory.viaRounds
        viaIsThere = memory.viaIsThere
        triedRounds = memory.triedRounds
        marks = memory.marks
        visited = 0
        isAtEdge = false
        isCutShort = false
        most = errand.most
        net = errand.net.toShort()
        present = errand.pressure.present
        share = errand.pressure.share
        ahead = when (errand.pressure.look) {
            Pressure.Look.BEST -> Costs.STEP
            else -> maxOf(costs.stepAhead, minOf(costs.stepAhead + present * AHEAD_SHARE / PERCENT, MOST_AHEAD))
        }
        isHard = errand.pressure.isHard
        trackMaps = ground.tracks[errand.sizes.number]
        trackUse = ground.trackUse[errand.sizes.number]
        viaMap = ground.vias[errand.sizes.number]
        viaUse = ground.viaUse[errand.sizes.number]
        markVias(errand)
        if (costs.alone > 0) company.leaveOut(errand.own.links)
        for (link in errand.own.links) markOwn(link, errand.sizes, window)
        queue.clear()
    }

    private fun markOwn(link: Link, sizes: SizeClass, window: Window) {
        for (kind in 0..layers) {
            link.stamp[sizes.number * (layers + 1) + kind].forEach { y, from, to ->
                if (y !in window.top..window.bottom) return@forEach
                val row = kind * plane + (y - top) * columns - left
                for (at in row + maxOf(from, window.left)..row + minOf(to, window.right)) marks[at] = markOf(at) + 1
            }
        }
    }

    /** The mark at a place, which is a new one where the last is of another round. */
    private fun markOf(at: Int): Int = marks[at].let { if (it ushr MARK_BITS == round) it else round shl MARK_BITS }

    private fun ownUse(at: Int): Int = markOf(at) and OWN_MASK

    private fun isGoal(at: Int): Boolean = markOf(at) and GOAL != 0

    /** Whether others are at the place [global] of the [layer], which is [local] in the window. */
    private fun isUsed(layer: Int, global: Int, local: Int): Boolean {
        val use = trackUse[layer][global].toInt()
        return use > 0 && use > ownUse(layer * plane + local)
    }

    /** Notes where vias of the net are, and where others would be too close to them. */
    private fun markVias(errand: Errand) {
        val reach = (errand.sizes.holeToHole + errand.sizes.via.drill) / lattice.pitch.toDouble()
        val most = reach.toInt()
        for (via in errand.own.vias) {
            val x = via % lattice.width - left
            val y = via / lattice.width - top
            for (dy in -most..most) {
                val aside = ceil(sqrt(reach * reach - dy * dy)).toInt() - 1
                for (dx in -aside..aside) markVia(x + dx, y + dy, isThere = dx == 0 && dy == 0)
            }
        }
    }

    private fun markVia(x: Int, y: Int, isThere: Boolean) {
        val at = y * columns + x
        if (!isInside(x, y) || (viaRounds[at] == round && viaIsThere[at])) return
        viaRounds[at] = round
        viaIsThere[at] = isThere
    }

    private fun isInside(x: Int, y: Int): Boolean = x in 0 until columns && y in 0 until rows

    private inline fun forEachPlace(places: List<Runs>, action: (layer: Int, x: Int, y: Int) -> Unit) {
        for (layer in 0 until layers) {
            places[layer].forEach { row, from, to ->
                val y = row - top
                val last = if (y in 0 until rows) minOf(to - left, columns - 1) else -1
                for (x in maxOf(from - left, 0)..last) action(layer, x, y)
            }
        }
    }

    private fun isOpenTo(owner: Short): Boolean = owner == Ground.FREE || owner == net

    private fun isBlocked(layer: Int, global: Int, local: Int): Boolean =
        !isOpenTo(trackMaps[layer][global]) || (isHard && isUsed(layer, global, local))

    private fun global(x: Int, y: Int) = (y + top) * lattice.width + x + left

    private fun markGoals(errand: Errand): Boolean {
        goalLeft = Int.MAX_VALUE
        goalTop = Int.MAX_VALUE
        goalRight = -1
        goalBottom = -1
        isGoalLayer.fill(false)
        forEachPlace(errand.ends.second) { layer, x, y ->
            if (isBlocked(layer, global(x, y), y * columns + x)) return@forEachPlace
            (layer * plane + y * columns + x).let { marks[it] = markOf(it) or GOAL }
            isGoalLayer[layer] = true
            goalLeft = minOf(goalLeft, x)
            goalRight = maxOf(goalRight, x)
            goalTop = minOf(goalTop, y)
            goalBottom = maxOf(goalBottom, y)
        }
        return goalRight >= 0
    }

    private fun start(errand: Errand): Boolean {
        val isAnyBest = errand.best != null && start(errand.best, 0)
        val isAny = start(errand.ends.first, if (isAnyBest) costs.via else 0)
        return isAny || isAnyBest
    }

    /** Has ways start at all [places] that are free, which costs so much [more], and says whether there are any. */
    private fun start(places: List<Runs>, more: Int): Boolean {
        var isAny = false
        forEachPlace(places) { layer, x, y ->
            val global = global(x, y)
            if (isBlocked(layer, global, y * columns + x)) return@forEachPlace
            isAny = true
            offer(layer * plane + y * columns + x, x, y, more + useCost(layer, global, y * columns + x), START)
        }
        return isAny
    }

    /** Notes where the vias of the net are, once it is known where the way may end. */
    private fun boundOwnVias(errand: Errand) {
        ownLeft = Int.MAX_VALUE
        ownTop = Int.MAX_VALUE
        ownRight = -1
        ownBottom = -1
        fromOwn = Int.MAX_VALUE
        for (via in errand.own.vias) {
            val x = via % lattice.width - left
            val y = via / lattice.width - top
            if (!isInside(x, y)) continue
            ownLeft = minOf(ownLeft, x)
            ownRight = maxOf(ownRight, x)
            ownTop = minOf(ownTop, y)
            ownBottom = maxOf(ownBottom, y)
            fromOwn = minOf(fromOwn, along(x, y))
        }
    }

    /** What is still to be paid from a place on [layer], more or less. */
    private fun rest(layer: Int, x: Int, y: Int): Int {
        val along = along(x, y)
        if (isGoalLayer[layer]) return along
        if (ownRight < 0) return along + costs.via
        val toOwn = apart(off(x, ownLeft, ownRight), off(y, ownTop, ownBottom))
        return minOf(along + costs.via, maxOf(along, toOwn + fromOwn))
    }

    /** How far [at] is from what is between [first] and [last]. */
    private fun off(at: Int, first: Int, last: Int): Int = if (at < first) first - at else maxOf(at - last, 0)

    private fun apart(dx: Int, dy: Int): Int = ahead * maxOf(dx, dy) + DIAGONAL_AHEAD * minOf(dx, dy)

    /**
     * What the steps that are left cost from here, more or less. Where that is more than the least it can be, the way found may not be the
     * very cheapest, but far fewer places are looked at.
     */
    private fun along(x: Int, y: Int): Int = apart(off(x, goalLeft, goalRight), off(y, goalTop, goalBottom))

    private fun history(layer: Int, at: Int): Int = ground.history[layer][at].let {
        if (share ==
            Pressure.WHOLE
        ) {
            it.toInt()
        } else {
            it * share / Pressure.WHOLE
        }
    }

    private fun useCost(layer: Int, global: Int, local: Int): Int =
        history(layer, global) + if (isUsed(layer, global, local)) present else 0

    private fun offer(at: Int, x: Int, y: Int, cost: Int, by: Int) {
        val now = states[at]
        // What was gone on from is settled.
        if ((now ushr ROUND_SHIFT).toInt() == round && (now.toInt() <= cost || byOf(now) >= DONE)) return
        val all = cost + rest(at / plane, x, y)
        if (isTooDear(all)) return
        states[at] = stateOf(cost, by)
        queue.add(all, at, cost)
    }

    /** Whether a way that costs [all] is out of the question, which is noted then. */
    private fun isTooDear(all: Int): Boolean = (all > most).also { if (it) isCutShort = true }

    /** Whether a way through [at] was gone on from. */
    private fun isDone(at: Int): Boolean = states[at].let { (it ushr ROUND_SHIFT).toInt() == round && byOf(it) >= DONE }

    private fun stateOf(cost: Int, by: Int): Long = (round.toLong() shl ROUND_SHIFT) or (by.toLong() shl BY_SHIFT) or cost.toLong()

    private fun byOf(state: Long): Int = (state ushr BY_SHIFT).toInt() and BY_MASK

    private fun run(most: Int): Int {
        while (true) {
            val at = queue.removeFirst()
            if (at < 0) return NONE
            if (visited > most) return TOO_FAR
            val state = states[at]
            val by = byOf(state)
            // A cheaper way there was found after this one, and has been followed already.
            if (queue.lastTag != state.toInt() || by >= DONE) continue
            if (isGoal(at)) return at
            visited++
            states[at] = stateOf(state.toInt(), by + DONE)
            expand(at, by, state.toInt())
        }
    }

    private fun expand(at: Int, by: Int, cost: Int) {
        layer = at / plane
        inPlane = at - layer * plane
        y = inPlane / columns
        x = inPlane - y * columns
        this.cost = cost
        if (costs.isOpen[layer]) goAlong(by)
        val isTried = by in VIA until START || layers == 1 || triedRounds[inPlane] == round
        if (!isTried) goThrough()
    }

    /**
     * Goes on to the places around. Most of the time of a whole auto trace goes by in here, so all that is the same for each of them is looked
     * up once, and what rules out the most is looked at first.
     */
    private fun goAlong(by: Int) {
        val states = states
        val stepCosts = costs.step[layer]
        val tracks = trackMaps[layer]
        val first = layer * plane
        val here = global(x, y)
        val width = lattice.width
        for (way in 0 until WAYS) {
            val nextX = x + stepX[way]
            val nextY = y + stepY[way]
            if (!isInside(nextX, nextY)) {
                isAtEdge = true
                continue
            }
            val turn = if (by < WAYS) turnCosts[(way - by) and (WAYS - 1)] else 0
            val at = first + nextY * columns + nextX
            val step = cost + stepCosts[way] + turn
            // Most places around have been gone on from already, so that is looked at first.
            if (turn < 0 || bestAt(states[at]) <= step) continue
            val global = here + stepY[way] * width + stepX[way]
            if (isOpenTo(tracks[global])) step(at, global, way, step)
        }
    }

    /** What the best way so far to a place with this [state] costs, or 0 where it was gone on from, as there is none better. */
    private fun bestAt(state: Long): Int {
        if ((state ushr ROUND_SHIFT).toInt() != round) return Int.MAX_VALUE
        return if (byOf(state) >= DONE) 0 else state.toInt()
    }

    /** Goes on in the direction [way] to the place [at], which is [global] on the lattice, where it costs [soFar] without what is there. */
    private fun step(at: Int, global: Int, way: Int, soFar: Int) {
        val use = trackUse[layer][global].toInt()
        val isUsed = use > 0 && use > ownUse(at)
        val price = soFar - cost + history(layer, global) + if (isUsed) present else 0
        val best = bestAt(states[at])
        if ((isUsed && isHard) || best <= cost + minOf(price, Costs.MOST)) return
        val isAlone = costs.alone > 0 && !company.isAt(layer, global, way % Company.AXES)
        val whole = cost + minOf(price + if (isAlone) costs.alone else 0, Costs.MOST)
        if (best <= whole) return
        val all = whole + rest(layer, x + stepX[way], y + stepY[way])
        if (!isTooDear(all)) {
            states[at] = stateOf(whole, way)
            queue.add(all, at, whole)
        }
    }

    private fun goThrough() {
        triedRounds[inPlane] = round
        val global = global(x, y)
        val price = viaPrice(global)
        if (price == CLOSED) return
        for (other in 0 until layers) {
            val at = other * plane + inPlane
            val isShut = other == layer || isDone(at) || isBlocked(other, global, inPlane)
            val isOfUse = !isShut && (costs.isOpen[other] || isGoal(at))
            if (isOfUse) offer(at, x, y, cost + minOf(price + useCost(other, global, inPlane), Costs.MOST), VIA + layer)
        }
    }

    /** What a via costs here, which is nothing where the net has one, or [CLOSED]. */
    private fun viaPrice(global: Int): Int {
        val isNear = viaRounds[inPlane] == round
        if (isNear && viaIsThere[inPlane]) return 0
        // New vias are only tried at every other place, which halves the work and hides next to nothing.
        val isLeftOut = (x + y + left + top) and 1 == 1
        if (isNear || isLeftOut || !isOpenTo(viaMap[global])) return CLOSED
        val isUsed = viaUse[global].toInt().let { it > 0 && it > ownUse(layers * plane + inPlane) }
        return if (isUsed && isHard) CLOSED else costs.via + history(layers, global) + if (isUsed) VIA_PRESSURE * present else 0
    }

    private fun trace(end: Int): IntArray {
        val way = ArrayList<Int>()
        var at = end
        while (true) {
            val layer = at / plane
            val inPlane = at - layer * plane
            way += layer * lattice.size + global(inPlane % columns, inPlane / columns)
            val by = byOf(states[at]).let { if (it >= DONE) it - DONE else it }
            at = when {
                by == START -> break
                by >= VIA -> (by - VIA) * plane + inPlane
                else -> at - stepY[by] * columns - stepX[by]
            }
        }
        way.reverse()
        return way.toIntArray()
    }

    companion object {
        private val NOTHING = SearchMemory()
        private const val NONE = -1
        private const val TOO_FAR = -2

        /** Stands for a price where nothing can be. */
        private const val CLOSED = -1

        /** How many places are looked at before a look from the other end, and how many there. */
        private const val FIRST_LOOK = 20_000
        private const val LOOK_BACK = 4_000

        private const val WAYS = 8
        private const val DIAGONAL_AHEAD = 4
        private const val VIA = 8

        /** The higher the pressure, the more each step ahead is taken to cost, as others are in the way there too, up to this. */
        private const val MOST_AHEAD = 20
        private const val AHEAD_SHARE = 30
        private const val PERCENT = 100

        /** The most layers there can be, after [VIA]. */
        private const val START = 8 + 40
        private const val DONE = 64
        private const val BY_SHIFT = 32
        private const val BY_MASK = 127
        private const val ROUND_SHIFT = 40
        private const val OWN_BITS = 11
        private const val OWN_MASK = (1 shl OWN_BITS) - 1
        private const val GOAL = 1 shl OWN_BITS
        const val MARK_BITS = OWN_BITS + 1

        /** Vias take up more room than a piece of track, so they give way first. */
        private const val VIA_PRESSURE = 3
    }
}

/** Numbers by rising keys, where no key is lower than the last one taken by more than nothing, nor higher by more than all buckets. */
internal class BucketQueue {
    private val heads = IntArray(COUNT) { NONE }
    private var next = IntArray(START_SIZE)
    private var items = IntArray(START_SIZE)
    private var tags = IntArray(START_SIZE)
    private var used = 0
    private var held = 0
    private var key = -1
    private var free = NONE

    /** What the number that was taken last was added with. */
    var lastTag: Int = 0
        private set

    fun clear() {
        if (held > 0) heads.fill(NONE)
        used = 0
        held = 0
        key = -1
        free = NONE
    }

    fun add(at: Int, item: Int, tag: Int) {
        // The first ones can be of any order; those that are too far off wait in the last bucket there is.
        if (held == 0 && used == 0) key = at
        if (at < key && abs(at - key) < COUNT) key = at
        val cell = if (free != NONE) free.also { free = next[it] } else grown()
        items[cell] = item
        tags[cell] = tag
        val bucket = at and MASK
        next[cell] = heads[bucket]
        heads[bucket] = cell
        held++
    }

    private fun grown(): Int {
        if (used == items.size) {
            next = next.copyOf(used * 2)
            items = items.copyOf(used * 2)
            tags = tags.copyOf(used * 2)
        }
        return used++
    }

    /** Takes the number with the lowest key, or gives -1 where there is none. */
    fun removeFirst(): Int {
        if (held == 0) return -1
        while (heads[key and MASK] == NONE) key++
        val cell = heads[key and MASK]
        heads[key and MASK] = next[cell]
        next[cell] = free
        free = cell
        held--
        lastTag = tags[cell]
        return items[cell]
    }

    private companion object {
        const val NONE = -1
        const val COUNT = 1 shl 16
        const val MASK = COUNT - 1
        const val START_SIZE = 1024
    }
}
