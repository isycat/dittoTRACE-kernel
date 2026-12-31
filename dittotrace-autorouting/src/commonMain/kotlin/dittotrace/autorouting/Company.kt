package dittotrace.autorouting

import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Where a track would run right beside one of another net, as near as it may be, and the same way: such tracks make bundles, which leave
 * more room for others and are easier to follow. For each place there is a count for each of the four ways a track can go through it.
 */
internal class Company(private val ground: Ground, private val own: OwnCompany = OwnCompany()) {
    private val lattice = ground.lattice

    private val maps = ground.company.toTypedArray()
    private val size = lattice.size

    /**
     * Leaves out the [links], which are of the net that is asked about and are on the maps. That is to be said before each look at places,
     * as others can have the same notes.
     */
    fun leaveOut(links: List<Link>) = own.load(links, size * lattice.layers)

    /** Whether a track through [at] on [layer] along the [axis] has one of another net beside it. */
    fun isAt(layer: Int, at: Int, axis: Int): Boolean {
        val all = maps[layer][at]
        return all != 0 && ((all - own[layer * size + at]) ushr (axis * BITS)) and MASK != 0
    }

    companion object {
        /** The ways a track can go through a place: up, up to the right, along, and down to the right. */
        const val AXES = 4
        private const val HALF_OF_ALL = 2
        internal const val BITS = 8
        private const val MASK = (1 shl BITS) - 1

        /** The way of a step that leads [by] so many places further where each row has [width] of them. */
        fun axisOf(by: Int, width: Int): Int = when (if (by < 0) -by else by) {
            width -> 0
            width - 1 -> 1
            1 -> HALF_OF_ALL
            else -> HALF_OF_ALL + 1
        }

        /** Puts [link] on the maps of [ground], or takes it off where [by] is -1. */
        fun change(ground: Ground, link: Link, by: Int) {
            val size = ground.lattice.size
            for (one in link.company) {
                val place = one / AXES
                ground.company[place / size][place % size] += by * (1 shl (one % AXES * BITS))
            }
        }

        /** The places beside the way over [places] and how it goes there, where tracks have to be [reach] apart, middle to middle. */
        fun of(places: IntArray, reach: Double, lattice: Lattice): IntArray {
            val straight = ceil(reach / lattice.pitch - SLACK).toInt()
            val slanted = ceil(reach * sqrt(2.0) / lattice.pitch - SLACK).toInt()
            val all = IntArray((places.size - 1).coerceAtLeast(0) * PER_STEP)
            var count = 0
            fun add(place: Int, axis: Int) {
                val aside = if (axis % HALF_OF_ALL == 0) straight else slanted
                val across = if (axis == HALF_OF_ALL) 0 else aside
                val down = if (axis == HALF_OF_ALL) aside else 0
                val at = place % lattice.size
                val x = at % lattice.width
                val y = at / lattice.width
                val first = place - at
                if (lattice.whole.contains(x - across, y - down)) all[count++] = (first + lattice.index(x - across, y - down)) * AXES + axis
                if (lattice.whole.contains(x + across, y + down)) all[count++] = (first + lattice.index(x + across, y + down)) * AXES + axis
            }
            for (i in 1 until places.size) {
                if (places[i] / lattice.size != places[i - 1] / lattice.size) continue
                val axis = axisOf(places[i] - places[i - 1], lattice.width)
                add(places[i - 1], axis)
                add(places[i], axis)
            }
            return all.copyOf(count)
        }

        private const val SLACK = 0.001
        private const val PER_STEP = 4
    }
}

/**
 * What the links of a net add to the counts of [Company], which is no company for it. They are at few places, so there is only room for the
 * parts of the board that they come through. Searches of which only one is under way at a time share it.
 */
internal class OwnCompany {
    private var parts: Array<IntArray> = emptyArray()

    /** Parts with nothing in them any more, for the next links, so that there are only as many as the largest net takes. */
    private val spare = ArrayList<IntArray>()
    private var loaded: List<IntArray> = emptyList()

    operator fun get(place: Int): Int = parts[place ushr PART_BITS][place and IN_PART]

    /** Has the counts of the [links] and of no others, on a board with so many [places] on all its layers. */
    fun load(links: List<Link>, places: Int) {
        for (all in loaded) {
            for (one in all) {
                val place = one / Company.AXES
                parts[place ushr PART_BITS][place and IN_PART] = 0
            }
        }
        for (all in loaded) for (one in all) release(one / Company.AXES ushr PART_BITS)
        val count = (places + IN_PART) ushr PART_BITS
        if (parts.size != count) parts = Array(count) { NOTHING }
        for (link in links) {
            link.company.forEach {
                val place = it / Company.AXES
                set(place, get(place) + (1 shl (it % Company.AXES * Company.BITS)))
            }
        }
        loaded = links.map(Link::company)
    }

    private fun release(number: Int) {
        if (parts[number] === NOTHING) return
        spare += parts[number]
        parts[number] = NOTHING
    }

    private fun set(place: Int, count: Int) {
        val number = place ushr PART_BITS
        if (parts[number] === NOTHING) parts[number] = spare.removeLastOrNull() ?: IntArray(IN_PART + 1)
        parts[number][place and IN_PART] = count
    }

    private companion object {
        const val PART_BITS = 10
        const val IN_PART = (1 shl PART_BITS) - 1

        /** Stands for each part that nothing was in yet. It is never written to. */
        val NOTHING = IntArray(IN_PART + 1)
    }
}
