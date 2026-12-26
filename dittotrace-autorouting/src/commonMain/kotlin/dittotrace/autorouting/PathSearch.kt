package dittotrace.autorouting

import kotlin.math.abs

/** What a search is for: the ways that may be started from, where they may end, and what they may use. */
internal class Errand(
    val net: Int,
    val sizes: SizeClass,
    val window: Window,
    /** Where the way can start and end, for each layer. */
    val sources: List<Runs>,
    val targets: List<Runs>,
    /** The vias that the net has got already. */
    val vias: List<Int>,
    /** The links of the net that are on the maps. They are in nobody's way here. */
    val own: List<Link>,
    val pressure: Pressure,
) {
    /** The same from the other end. */
    fun turned(): Errand = Errand(net, sizes, window, targets, sources, vias, own, pressure)
}

/** Finds the cheapest way from one part of a net to another. One thread uses it at a time, and it keeps its memory for the next one. */
internal class PathSearch(private val ground: Ground, private val costs: Costs) {
    private val lattice = ground.lattice
    private val layers = lattice.layers

    // The state of each place in the window: the round it is of, how it was come to, and what that has cost. All is in one number, as
    // most of the time goes into waiting for memory.
    private var states = LongArray(0)
    private var viaRounds = IntArray(0)
    private var viaIsThere = BooleanArray(0)

    // The round in which a via was tried at each place. The first one leads to all layers, so no later one can be cheaper.
    private var triedRounds = IntArray(0)

    // The round, whether the way may end at the place, and how often links of the net itself are on the maps there; those for vias come
    // after the last layer.
    private var marks = IntArray(0)
    private var round = 0

    private val queue = BucketQueue()

    // The errand under way.
    private var left = 0
    private var top = 0
    private var columns = 0
    private var rows = 0
    private var plane = 0
    private var net: Short = 0
    private var present = 0
    private var isHard = false
    private var goalLeft = 0
    private var goalTop = 0
    private var goalRight = 0
    private var goalBottom = 0
    private lateinit var trackMaps: Array<ShortArray>
    private lateinit var trackUse: Array<ShortArray>
    private lateinit var viaMap: ShortArray
    private lateinit var viaUse: ShortArray

    /** Whether the last search came to the edge of its window, so that there may be a way in a larger one. */
    var isAtEdge: Boolean = false
        private set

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
        return if (end < 0) null else trace(end)
    }

    /** The place where the way ends, [NONE], or [TOO_FAR] where more than [most] places would have to be looked at. */
    private fun search(errand: Errand, most: Int): Int {
        prepare(errand)
        return if (markGoals(errand) && start(errand)) run(most) else NONE
    }

    private fun prepare(errand: Errand) {
        val window = errand.window
        left = window.left
        top = window.top
        columns = window.width
        rows = window.height
        plane = columns * rows
        if (plane * layers > states.size) {
            val size = plane * layers
            states = LongArray(size)
            marks = IntArray(size + size / layers)
            round = 0
        }
        if (plane > viaRounds.size) {
            viaRounds = IntArray(plane)
            viaIsThere = BooleanArray(plane)
            triedRounds = IntArray(plane)
        }
        if (++round == MOST_ROUNDS) startOver()
        visited = 0
        isAtEdge = false
        net = errand.net.toShort()
        present = errand.pressure.present
        isHard = errand.pressure.isHard
        trackMaps = ground.tracks[errand.sizes.number]
        trackUse = ground.trackUse[errand.sizes.number]
        viaMap = ground.vias[errand.sizes.number]
        viaUse = ground.viaUse[errand.sizes.number]
        markVias(errand)
        for (link in errand.own) markOwn(link, errand.sizes, window)
        queue.clear()
    }

    /** Forgets all rounds before, as their numbers will be used again. */
    private fun startOver() {
        states.fill(0)
        marks.fill(0)
        viaRounds.fill(0)
        triedRounds.fill(0)
        round = 1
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
        for (via in errand.vias) {
            val x = via % lattice.width - left
            val y = via / lattice.width - top
            for (dy in -most..most) {
                for (dx in -most..most) {
                    val isInside = x + dx in 0 until columns && y + dy in 0 until rows
                    if (!isInside || dx * dx + dy * dy >= reach * reach) continue
                    val at = (y + dy) * columns + x + dx
                    if (viaRounds[at] == round && viaIsThere[at]) continue
                    viaRounds[at] = round
                    viaIsThere[at] = dx == 0 && dy == 0
                }
            }
        }
    }

    private inline fun forEachPlace(places: List<Runs>, action: (layer: Int, x: Int, y: Int) -> Unit) {
        for (layer in 0 until layers) {
            places[layer].forEach { row, from, to ->
                val y = row - top
                if (y in 0 until rows) for (x in maxOf(from - left, 0)..minOf(to - left, columns - 1)) action(layer, x, y)
            }
        }
    }

    private fun isBlocked(layer: Int, global: Int, local: Int): Boolean {
        val owner = trackMaps[layer][global]
        return (owner != Ground.FREE && owner != net) || (isHard && isUsed(layer, global, local))
    }

    private fun global(x: Int, y: Int) = (y + top) * lattice.width + x + left

    private fun markGoals(errand: Errand): Boolean {
        goalLeft = Int.MAX_VALUE
        goalTop = Int.MAX_VALUE
        goalRight = -1
        goalBottom = -1
        forEachPlace(errand.targets) { layer, x, y ->
            if (isBlocked(layer, global(x, y), y * columns + x)) return@forEachPlace
            (layer * plane + y * columns + x).let { marks[it] = markOf(it) or GOAL }
            goalLeft = minOf(goalLeft, x)
            goalRight = maxOf(goalRight, x)
            goalTop = minOf(goalTop, y)
            goalBottom = maxOf(goalBottom, y)
        }
        return goalRight >= 0
    }

    private fun start(errand: Errand): Boolean {
        var isAny = false
        forEachPlace(errand.sources) { layer, x, y ->
            val global = global(x, y)
            if (isBlocked(layer, global, y * columns + x)) return@forEachPlace
            isAny = true
            offer(layer * plane + y * columns + x, x, y, useCost(layer, global, y * columns + x), START)
        }
        return isAny
    }

    /**
     * What is still to be paid from here, more or less. Where that is more than the least it can be, the way found may not be the very
     * cheapest, but far fewer places are looked at.
     */
    private fun rest(x: Int, y: Int): Int {
        val dx = if (x < goalLeft) {
            goalLeft - x
        } else if (x > goalRight) {
            x - goalRight
        } else {
            0
        }
        val dy = if (y < goalTop) {
            goalTop - y
        } else if (y > goalBottom) {
            y - goalBottom
        } else {
            0
        }
        return costs.stepAhead * maxOf(dx, dy) + DIAGONAL_AHEAD * minOf(dx, dy)
    }

    private fun useCost(layer: Int, global: Int, local: Int): Int =
        ground.history[layer][global] + if (isUsed(layer, global, local)) present else 0

    private fun offer(at: Int, x: Int, y: Int, cost: Int, by: Int) {
        val now = states[at]
        // What was gone on from is settled.
        if ((now ushr ROUND_SHIFT).toInt() == round && (now.toInt() <= cost || byOf(now) >= DONE)) return
        states[at] = stateOf(cost, by)
        queue.add(cost + rest(x, y), at, cost)
    }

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
        val layer = at / plane
        val inPlane = at - layer * plane
        val y = inPlane / columns
        val x = inPlane - y * columns
        if (costs.isOpen[layer]) goAlong(layer, x, y, by, cost)
        goThrough(layer, x, y, inPlane, by, cost)
    }

    private fun goAlong(layer: Int, x: Int, y: Int, by: Int, cost: Int) {
        val isUpright = costs.isUpright[layer]
        val owners = trackMaps[layer]
        val history = ground.history[layer]
        for (way in 0 until WAYS) {
            val turn = if (by < WAYS) TURN_COSTS[(way - by) and (WAYS - 1)] else 0
            val nextX = x + STEP_X[way]
            val nextY = y + STEP_Y[way]
            if (nextX < 0 || nextY < 0 || nextX >= columns || nextY >= rows) {
                isAtEdge = true
                continue
            }
            if (turn < 0) continue
            val local = nextY * columns + nextX
            val at = layer * plane + local
            // Most places around have been gone on from already.
            val state = states[at]
            val isKnown = (state ushr ROUND_SHIFT).toInt() == round
            if (isKnown && byOf(state) >= DONE) continue
            val isDiagonal = way and 1 == 1
            val isAcross = !isDiagonal && (way and 2 == 0) != isUpright
            val step = (if (isDiagonal) Costs.DIAGONAL else Costs.STEP) + turn + if (isAcross) costs.across else 0
            if (isKnown && state.toInt() <= cost + step) continue
            val global = global(nextX, nextY)
            val owner = owners[global]
            if (owner != Ground.FREE && owner != net) continue
            val isUsed = isUsed(layer, global, local)
            if (isHard && isUsed) continue
            val whole = cost + minOf(step + history[global] + if (isUsed) present else 0, Costs.MOST)
            if (isKnown && state.toInt() <= whole) continue
            states[at] = stateOf(whole, way)
            queue.add(whole + rest(nextX, nextY), at, whole)
        }
    }

    private fun goThrough(layer: Int, x: Int, y: Int, inPlane: Int, by: Int, cost: Int) {
        if (by in VIA until START || layers == 1 || triedRounds[inPlane] == round) return
        triedRounds[inPlane] = round
        val global = global(x, y)
        val isThere = viaRounds[inPlane] == round && viaIsThere[inPlane]
        var price = 0
        if (!isThere) {
            // New vias are only tried at every other place, which halves the work and hides next to nothing.
            if ((x + y + left + top) and 1 == 1) return
            val owner = viaMap[global]
            val isUsed = viaUse[global].toInt().let { it > 0 && it > ownUse(layers * plane + inPlane) }
            val isShut = viaRounds[inPlane] == round || (owner != Ground.FREE && owner != net) || (isHard && isUsed)
            if (isShut) return
            price = costs.via + ground.history[layers][global] + if (isUsed) VIA_PRESSURE * present else 0
        }
        for (other in 0 until layers) {
            val at = other * plane + inPlane
            if (other == layer || isDone(at) || isBlocked(other, global, inPlane)) continue
            if (!costs.isOpen[other] && !isGoal(at)) continue
            offer(at, x, y, cost + minOf(price + useCost(other, global, inPlane), Costs.MOST), VIA + layer)
        }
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
                else -> at - STEP_Y[by] * columns - STEP_X[by]
            }
        }
        way.reverse()
        return way.toIntArray()
    }

    companion object {
        private const val NONE = -1
        private const val TOO_FAR = -2

        /** How many places are looked at before a look from the other end, and how many there. */
        private const val FIRST_LOOK = 20_000
        private const val LOOK_BACK = 4_000

        private const val WAYS = 8
        private const val DIAGONAL_AHEAD = 4
        private const val VIA = 8

        /** The most layers there can be, after [VIA]. */
        private const val START = 8 + 40
        private const val DONE = 64
        private const val BY_SHIFT = 32
        private const val BY_MASK = 127
        private const val ROUND_SHIFT = 40
        private const val OWN_BITS = 11
        private const val OWN_MASK = (1 shl OWN_BITS) - 1
        private const val GOAL = 1 shl OWN_BITS
        private const val MARK_BITS = OWN_BITS + 1

        /** As many rounds as there is room for in marks. */
        private const val MOST_ROUNDS = 1 shl (Int.SIZE_BITS - MARK_BITS)

        /** Vias take up more room than a piece of track, so they give way first. */
        private const val VIA_PRESSURE = 3

        // The ways to the next places, clockwise from straight up: the odd ones are the diagonals.
        private val STEP_X = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
        private val STEP_Y = intArrayOf(-1, -1, 0, 1, 1, 1, 0, -1)

        /** What it costs to go on in a direction so many eighths of a turn from the last one. Sharper turns are not made. */
        private val TURN_COSTS = intArrayOf(0, Costs.EIGHTH_TURN, Costs.QUARTER_TURN, -1, -1, -1, Costs.QUARTER_TURN, Costs.EIGHTH_TURN)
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
