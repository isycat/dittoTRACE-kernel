package dittotrace.autorouting

import dittotrace.geometry.Polyline
import kotlin.math.abs

/** Copper of a net that is joined already. */
internal class Part(
    /** Where it is on each layer. */
    val places: List<Runs>,
    /** Where narrow tracks can start too, though wide ones can not. */
    val narrowPlaces: List<Runs>?,
    /** The ways from pads to places outside of them, or off their middle, by the place. */
    val leads: Map<Int, Polyline>,
    /** Whether it is but a via that somebody has put there, for tracks to change layers at. */
    val isHint: Boolean = false,
) {
    /** How many places there are. */
    val count: Int = places.sumOf { it.count }

    fun placesFor(isNarrow: Boolean): List<Runs> = if (isNarrow) narrowPlaces ?: places else places
}

/** Two parts of a net that are to be joined, and where they are nearest to each other. */
internal class Missing(val from: Int, val to: Int, val box: Window) {
    /** How far around [box] a way is looked for. */
    var margin: Int = LEAST_MARGIN + (box.width + box.height) / MARGIN_SHARE

    /** Whether there is no way at all, wherever others go. */
    var isShut: Boolean = false

    /** How often the way for it was in the way of others. */
    var clashes: Int = 0

    fun copy(): Missing = Missing(from, to, box).also {
        it.margin = margin
        it.isShut = isShut
        it.clashes = clashes
    }

    private companion object {
        const val LEAST_MARGIN = 20
        const val MARGIN_SHARE = 12
    }
}

/** What a link joins, and the ways from pads to its first place and to its last one, where they do not begin on it. */
internal class Ends(val from: Int, val to: Int, val leads: Pair<Polyline?, Polyline?>)

/**
 * A way that joins two pieces of a net. Those are parts, by their numbers, or other links, for which the number of parts is added
 * to the [number] of the link.
 */
internal class Link(val number: Int, val sizes: SizeClass, val places: IntArray, ends: Ends, val missing: Missing, lattice: Lattice) {
    val from: Int = ends.from
    val to: Int = ends.to
    val leads: Pair<Polyline?, Polyline?> = ends.leads

    /** The places it keeps other nets from, for each class: those for tracks on each layer, then those for vias. */
    var stamp: List<Runs> = emptyList()

    /** The places right beside it, each with the way it goes there, as [Company] has them. */
    var company: IntArray = IntArray(0)

    /** The least area that all of its places are in. */
    val bounds: Window = boundsOf(places.indices, lattice)

    /** The least area that the places with the indices in [range] are in. */
    fun boundsOf(range: IntRange, lattice: Lattice): Window {
        var all = Window(0, 0, -1, -1)
        for (i in range) {
            val place = places[i]
            val x = place % lattice.size % lattice.width
            val y = place % lattice.size / lattice.width
            if (!all.contains(x, y)) all = all.merged(Window(x, y, x, y))
        }
        return all
    }
}

/** A net that is to be routed. */
internal class NetPlan(
    val net: Int,
    /** What maps call the net. */
    val number: Int,
    val sizes: SizeClass,
    val parts: List<Part>,
    val missing: List<Missing>,
) {
    /** How much of what places cost others this pays, in percent. */
    var share: Int = Pressure.WHOLE
    val links = ArrayList<Link>()
    private var nextLink = 0

    /** One that is changed on its own, but the same now. */
    fun copy(): NetPlan = NetPlan(net, number, sizes, parts, missing.map { it.copy() }).also {
        it.share = share
        it.become(this)
    }

    /** Takes over the links of [other], which stands for the same net. */
    fun become(other: NetPlan) {
        become(other.links.toList())
        nextLink = maxOf(nextLink, other.nextLink)
    }

    /** Has [links] and no others. */
    fun become(links: List<Link>) {
        this.links.clear()
        this.links += links
        skipNumbersOf(links)
    }

    /** Leaves out the numbers of [links], which can come from where the same net got numbers of its own. */
    private fun skipNumbersOf(links: List<Link>) {
        nextLink = maxOf(nextLink, 1 + (links.maxOfOrNull { it.number } ?: -1))
    }

    /** How far around ways are looked for for each of what is missing, or less than 0 where there are none at all. */
    val looks: List<Int> get() = missing.map { if (it.isShut) -it.margin else it.margin }

    fun lookAsFarAs(looks: List<Int>) = missing.forEachIndexed { i, one ->
        one.margin = abs(looks[i])
        one.isShut = looks[i] < 0
    }

    /** The first of [count] numbers that no link has had yet. */
    fun newLinkNumbers(count: Int): Int = nextLink.also { nextLink += count }

    /** For each part and then for each of its [links], the number of the group of joined pieces that it is in. */
    fun groups(links: List<Link>): Groups = Groups(parts.size, links)

    /** The links [bad] and those that hang on them. */
    fun hangingOn(bad: List<Link>): Set<Link> {
        val all = bad.toCollection(LinkedHashSet())
        while (all.isNotEmpty()) {
            val numbers = all.mapTo(HashSet()) { parts.size + it.number }
            val more = links.filter { it !in all && (it.from in numbers || it.to in numbers) }
            if (more.isEmpty()) break
            all += more
        }
        return all
    }

    /** Takes out the links [gone] and puts in those of [news] that still have something to hang on, which it gives. */
    fun replace(gone: Set<Link>, news: List<Link>): List<Link> {
        links.removeAll(gone)
        val numbers = links.mapTo(HashSet()) { parts.size + it.number }
        fun isThere(piece: Int) = piece < parts.size || piece in numbers
        // One can hang on another that comes after it.
        val held = ArrayList<Link>()
        var left = news
        while (true) {
            val (ready, waiting) = left.partition { link ->
                (isThere(link.from) && isThere(link.to)).also { if (it) numbers += parts.size + link.number }
            }
            held += ready
            left = waiting
            if (ready.isEmpty() || waiting.isEmpty()) break
        }
        links += held
        skipNumbersOf(held)
        return held
    }
}

/** Which pieces of a net are joined. */
internal class Groups(private val partCount: Int, links: List<Link>) {
    /** For pieces that are not the lowest of their group one that is lower. */
    private val lower = HashMap<Int, Int>()

    init {
        links.forEach(::add)
    }

    /** Notes that [link] is there too. */
    fun add(link: Link) {
        join(partCount + link.number, link.from)
        join(partCount + link.number, link.to)
    }

    fun of(piece: Int): Int {
        var at = piece
        while (true) at = lower[at] ?: break
        // What was gone through is led there directly from now on.
        var passed = piece
        while (passed != at) passed = checkNotNull(lower.put(passed, at))
        return at
    }

    fun join(a: Int, b: Int) {
        val first = of(a)
        val second = of(b)
        if (first != second) lower[maxOf(first, second)] = minOf(first, second)
    }
}
