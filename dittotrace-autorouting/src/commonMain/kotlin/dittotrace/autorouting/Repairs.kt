package dittotrace.autorouting

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.connectivity.Gap
import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.intersection
import dittotrace.maths.rounded
import dittotrace.model.Severity
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import kotlin.random.Random

/** Makes a board better bit by bit: a change is only kept where less is missing or wrong after it. */
internal class Repairs(private val scope: Scope, private val stop: StopSign, private val random: Random) {
    /** A place that is to be mended: what is laid in [inner] is taken up again, and nothing is laid out of [area]. */
    private class Site(val inner: List<Box>, val reach: Int, val gap: Gap? = null, val isWholeNet: Boolean = false) {
        val outer: Box = inner.reduce(Box::merged).inflated(reach)
        val area: Box = outer.inflated(reach / 2)
    }

    /** [state] with what is missing laid beside all that is there, as far as that goes. */
    fun added(state: Standing, task: Task): Standing =
        if (state.score == 0) state else better(state, Pass(state.book, task.feeding(state.starved), stop, random).run())

    /**
     * Mends each place where something is missing or wrong, those that are far enough from each other at the same time. What comes
     * of all of them is judged at once, as filling zones and checking the board takes longer than laying a few tracks. What comes of it
     * has a score of [most] at most, or all stays as it is.
     */
    fun around(state: Standing, reach: Int, attempt: Int, most: Int = state.score): Standing {
        val all = if (attempt % FORCE_CYCLE == 0) {
            sites(state, state.gaps, reach)
        } else {
            val isWholeNet = attempt % (2 * FORCE_CYCLE) == 2 * FORCE_CYCLE - 1
            state.gaps.map { gap ->
                val all = if (isWholeNet) boxOf(state.book, gap).takeIf { it.area < LARGE } else null
                Site(listOf(all ?: gap.box), FORCE_REACH, gap, isWholeNet = all != null)
            } + sites(state, emptyList(), reach)
        }
        // An empty area would stand for the whole board.
        var left = all.filter { !areaOf(it).isEmpty }
        val books = arrayListOf(state.book)
        while (left.isNotEmpty() && !stop.isUp()) {
            val batch = ArrayList<Site>()
            for (site in left) if (batch.none { it.area.intersects(site.area) }) batch += site
            left = left - batch.toSet()
            books += mended(state, books.last(), batch, attempt)
        }
        // Where the last of them spoils it for the others, it is as far as it goes well.
        var count = books.lastIndex
        while (count > 0) {
            val area = all.map { it.area }.reduce(Box::merged)
            val now = if (books[count] === state.book) state else better(state, books[count], area, most)
            if (now !== state) return now
            count /= 2
        }
        return state
    }

    /** [book], which came from [state], with those of [sites] laid anew that got no worse by it. */
    private fun mended(state: Standing, book: RuleBook, sites: List<Site>, attempt: Int): RuleBook {
        val before = Try(book)
        // Where there are few places, several ways are tried for each of them at once, unless that takes too much time and memory.
        val isLarge = sites.any { it.gap == null && it.area.area > LARGE }
        val variants = if (isLarge) 1 else maxOf(1, MOST_TRIES / sites.size)
        val seeds = List(sites.size * variants) { random.nextInt() }
        val tries = mapInParallel(seeds.size) { i ->
            val site = sites[i / variants]
            val way = Way(attempt + i % variants, Random(seeds[i]))
            val gap = site.gap
            if (gap == null) relaid(state, before, site, way) else forced(before, site, gap, way)
        }
        val changes = sites.indices.mapNotNull { i ->
            val best = (0 until variants).map { tries[i * variants + it] }.minWith(compareBy({ it.gaps }, { it.vias }))
            if (best.gaps <= before.gaps) Change(book.facts.board, best.book) else null
        }
        return if (changes.isEmpty()) book else book.after(book.facts.board.edited { changes.forEach { it.applyTo(this) } })
    }

    /** What makes one try different from others. */
    private class Way(val variant: Int, val random: Random)

    /** The board of [book] with one place laid anew, before zones are filled. */
    private inner class Try(val book: RuleBook) {
        val gaps: Int = book.facts.connectivity.value.let { all -> scope.nets.sumOf { all.wiring(it).gaps.size } }
        val vias: Int = book.facts.board.all<Via>().size
    }

    /** What was taken out and put in. */
    private class Change(before: Board, book: RuleBook) {
        private val gone = ArrayList<Int>()
        private val news = ArrayList<BoardItem>()

        init {
            book.facts.board.items.changesSince(before.items) { handle, old, new ->
                if (old != null) gone += handle
                if (new != null) news += new
            }
        }

        fun applyTo(edit: Table.Editor<BoardItem>) {
            gone.forEach(edit::remove)
            news.forEach(edit::add)
        }
    }

    /** What comes of [before] with [book] where its score is no more than [most], or else [before]. One that is as good may lead on. */
    private fun better(before: Standing, book: RuleBook, area: Box? = null, most: Int = before.score): Standing {
        var now = before.after(book)
        if (area == null || now.score > before.score + MOST_HARM) return if (now.score <= most) now else before
        // New tracks can cut zones in two, which often takes no more than a via to mend.
        for (fineness in FINENESS_OF_MENDING) {
            if (now.score <= before.score || stop.isUp()) break
            val task = scope.task(area = area, fineness = fineness, care = 2).feeding(now.starved)
            now = listOf(now, now.after(Pass(now.book, task, stop, random).run())).minBy { it.score }
        }
        return if (now.score <= most) now else before
    }

    /** The places around [gaps] and around what is wrong. Those that meet are one where that is not much larger. */
    private fun sites(state: Standing, gaps: List<Gap>, reach: Int): List<Site> {
        val all = gaps.mapTo(ArrayList()) { gap ->
            val box = gap.box
            val isLong = box.width + box.height > LONG * reach
            Site(if (isLong) listOf(gap.from.at, gap.to.at).map { boxOf(it, it).inflated(reach) } else listOf(box.inflated(reach)), reach)
        }
        // Mere warnings are left for when nothing else is wrong.
        val faults = if (state.isSound) state.faults else state.faults.filter { it.severity == Severity.ERROR }
        faults.mapTo(all) { Site(listOf(boxOf(it.at, it.at).inflated(reach)), reach) }
        var i = 0
        while (i < all.size) {
            val other = (i + 1 until all.size).firstOrNull { all[it].isWithReachOf(all[i]) }
            if (other == null) {
                i++
            } else {
                all[i] = Site(all[i].inner + all.removeAt(other).inner, reach)
                i = 0
            }
        }
        return all.sortedBy { it.area.area }
    }

    private fun Site.isWithReachOf(other: Site): Boolean =
        outer.intersects(other.outer) && outer.merged(other.outer).area <= MOST_WASTE * (outer.area + other.outer.area)

    private fun areaOf(site: Site): Box = scope.options.area?.let { site.area.intersection(it) } ?: site.area

    /** The box of all that is joined at [gap] or is to be. */
    private fun boxOf(book: RuleBook, gap: Gap): Box {
        val net = gap.from.node.net
        var box = gap.box
        book.facts.view.forEach { if (it.net == net && scope.isOurs(it)) box = box.merged(it.box) }
        return box
    }

    private val Gap.box: Box get() = boxOf(from.at, to.at)

    private fun boxOf(a: Point, b: Point) = Box(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))

    /**
     * The board of [before] with the [gap] closed by pushing out what is in the way for it, and those that were pushed out laid anew, if
     * need be by pushing out others.
     */
    private fun forced(before: Try, site: Site, gap: Gap, way: Way): Try {
        val force = Force(scope)
        val variant = way.variant
        val random = way.random
        val area = areaOf(site)
        val fineness = FORCE_FINENESS[variant % FORCE_FINENESS.size]
        var net = gap.from.node.net
        // What is there of a net already can be what leaves no way for the rest of it.
        var now = if (site.isWholeNet) Try(without(before.book, net)) else before
        var best: Try? = null
        repeat(MOST_PUSHES) {
            val pushed = Pass(now.book, scope.task(listOf(net), area, fineness, care = 2 + variant).forcing(force), stop, random).run()
            pushed.facts.board.items.changesSince(now.book.facts.board.items) { _, _, item -> if (item != null) force.note(item.id) }
            val open = openIn(area, pushed, scope.nets)
            now = Try(Pass(pushed, scope.task(open, area, fineness, care = 2 + variant), stop, random).run())
            if (best.let { it == null || now.gaps < it.gaps }) best = now
            if (now.gaps < before.gaps || stop.isUp()) return checkNotNull(best)
            net = openIn(area, now.book, open).randomOrNull(random) ?: return now
        }
        return checkNotNull(best)
    }

    private fun without(book: RuleBook, net: Int): RuleBook = book.after(
        book.facts.board.edited { book.facts.view.forEach { if (it.net == net && scope.isOurs(it)) remove(it.key.handle) } },
    )

    /** Those of [nets] that have something open in [area]. */
    private fun openIn(area: Box, book: RuleBook, nets: List<Int>): List<Int> {
        val connectivity = book.facts.connectivity.value
        return nets.filter { net -> connectivity.wiring(net).gaps.any { it.box in area } }
    }

    /** The pieces of this that are out of [box]. */
    private fun TrackSegment.outside(box: Box): List<TrackSegment> {
        val way = end - start
        var from = 0.0
        var to = 1.0
        // The part between each two opposite sides, as shares of the whole.
        for ((at, step, least, most) in listOf(listOf(start.x, way.x, box.left, box.right), listOf(start.y, way.y, box.top, box.bottom))) {
            if (step == 0) continue
            val ends = listOf((least - at).toDouble() / step, (most - at).toDouble() / step)
            from = maxOf(from, ends.min())
            to = minOf(to, ends.max())
        }
        if (from >= to) return listOf(this)
        fun at(share: Double) = start + Point((way.x * share).rounded(), (way.y * share).rounded())
        return listOf(copy(end = at(from)), copy(start = at(to))).filter { it.start != it.end }
    }

    /**
     * The board of [before], which came from [state], with what was laid at [site] taken up again, and laid anew together with what was
     * missing there.
     */
    private fun relaid(state: Standing, before: Try, site: Site, way: Way): Try {
        val nets = HashSet<Int>()
        for (gap in state.gaps) if (gap.box in site.outer) nets += gap.from.node.net
        val bare = before.book.facts.board.edited {
            before.book.facts.view.forEach { item ->
                val track = item.item as? TrackSegment
                val isWhole = item.box in site.outer
                val isIn = (isWhole || track != null) && site.inner.any { it.intersects(item.box) }
                if (isIn && scope.isOurs(item)) {
                    remove(item.key.handle)
                    nets += item.net
                    if (!isWhole && track != null) for (rest in track.outside(site.outer)) add(rest.copy(id = Uuid.random(way.random)))
                }
            }
        }
        val area = areaOf(site)
        val task = scope.task(nets.sorted(), area, FINENESS[way.variant % FINENESS.size], care = 2 + way.variant).feeding(state.starved)
        return Try(Pass(before.book.after(bare), task, stop, way.random).run())
    }

    companion object {
        /** How much worse a change may make it at first. */
        private const val MOST_HARM = 6

        /** How fine the lattices of successive attempts are. */
        val FINENESS = listOf(4, 2, 5)

        /** The same where what zones lost is joined again. */
        private val FINENESS_OF_MENDING = listOf(2, 4, 5)

        /** Where others are pushed out there is little room to go between them, so coarse lattices are no good. */
        private val FORCE_FINENESS = listOf(4, 2, 5)

        /** How many places are laid anew at the same time at least, or ways tried for one. */
        private const val MOST_TRIES = 4

        /** The area of a place in square nanometres that is as much work as many small ones. */
        private const val LARGE = 4e14

        /** Of so many attempts one lays whole places anew, and the others push out what is in the way. */
        const val FORCE_CYCLE = 3

        /** How far around a gap others are pushed about, and how often. */
        private const val FORCE_REACH = 4_000_000
        private const val MOST_PUSHES = 12

        /** Of joints longer than so many times the reach only the ends are cleared. */
        private const val LONG = 8

        /** How many times as large as two sites the one made of them is at most. */
        private const val MOST_WASTE = 1.0
    }
}
