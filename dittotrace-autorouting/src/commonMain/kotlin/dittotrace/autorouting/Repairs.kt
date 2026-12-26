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
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import kotlin.random.Random

/** Makes a board better bit by bit: a change is only kept where less is missing or wrong after it. */
internal class Repairs(private val scope: Scope, private val stop: StopSign, private val random: Random) {
    /** A place that is to be mended: what is laid in [inner] is taken up again, and nothing is laid out of [area]. */
    private class Site(val inner: List<Box>, val reach: Int, val gap: Gap? = null) {
        val outer: Box = inner.reduce(Box::merged).inflated(reach)
        val area: Box = outer.inflated(reach / 2)
    }

    /** [state] with what is missing laid beside all that is there, as far as that goes. */
    fun added(state: Standing, task: Task): Standing =
        if (state.score == 0) state else better(state, Pass(state.book, task.feeding(state.starved), stop, random).run())

    /** Mends each place where something is missing or wrong, those that are far enough from each other at the same time. */
    fun around(state: Standing, reach: Int, attempt: Int): Standing {
        var now = state
        val all = if (attempt % FORCE_CYCLE == 0) {
            sites(state, state.gaps, reach)
        } else {
            state.gaps.map { Site(listOf(it.box), FORCE_REACH, it) } + sites(state, emptyList(), reach)
        }
        // An empty area would stand for the whole board.
        var left = all.filter { !areaOf(it).isEmpty }
        while (left.isNotEmpty() && !stop.isUp()) {
            val batch = ArrayList<Site>()
            for (site in left) if (batch.none { it.area.intersects(site.area) }) batch += site
            left = left - batch.toSet()
            now = mended(now, batch, attempt)
        }
        return now
    }

    private fun mended(state: Standing, sites: List<Site>, attempt: Int): Standing {
        val before = state.book.facts.board
        // Where there are few places, several ways are tried for each of them at once.
        val variants = maxOf(1, MOST_TRIES / sites.size)
        val seeds = List(sites.size * variants) { random.nextInt() }
        val tries = mapInParallel(seeds.size) { i ->
            val site = sites[i / variants]
            val variant = attempt + i % variants
            if (site.gap ==
                null
            ) {
                relaid(state, site, variant, Random(seeds[i]))
            } else {
                forced(state, site, site.gap, variant, Random(seeds[i]))
            }
        }
        val changes = sites.indices.mapNotNull { i ->
            val best = (0 until variants).map { tries[i * variants + it] }.minWith(compareBy({ it.gaps }, { it.vias }))
            if (best.gaps <= state.gaps.size) Change(before, best.book) else null
        }
        if (changes.isEmpty()) return state
        val area = sites.map { it.area }.reduce(Box::merged)
        val all = better(state, state.book.after(before.edited { changes.forEach { it.applyTo(this) } }), area)
        if (all !== state || changes.size == 1) return all
        // One of them may spoil it for the others.
        return changes.fold(state) { now, change ->
            better(now, now.book.after(now.book.facts.board.edited { change.applyTo(this) }), area)
        }
    }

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

    /** The one of the two that is better. Of two that are as good the later one is taken, as it may lead on. */
    private fun better(before: Standing, book: RuleBook, area: Box? = null): Standing {
        val now = before.after(book)
        if (now.score <= before.score) return now
        if (area == null || now.score > before.score + MOST_HARM) return before
        // New tracks can cut zones in two, which often takes no more than a via to mend.
        val again = now.after(Pass(now.book, scope.task(area = area, care = 2).feeding(now.starved), stop, random).run())
        return if (again.score <= before.score) again else before
    }

    /** The places around [gaps] and around what is wrong. Those that meet are one where that is not much larger. */
    private fun sites(state: Standing, gaps: List<Gap>, reach: Int): List<Site> {
        val all = gaps.mapTo(ArrayList()) { gap ->
            val box = gap.box
            val isLong = box.width + box.height > LONG * reach
            Site(if (isLong) listOf(gap.from.at, gap.to.at).map { boxOf(it, it).inflated(reach) } else listOf(box.inflated(reach)), reach)
        }
        state.faults.mapTo(all) { Site(listOf(boxOf(it.at, it.at).inflated(reach)), reach) }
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

    private val Gap.box: Box get() = boxOf(from.at, to.at)

    private fun boxOf(a: Point, b: Point) = Box(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))

    /**
     * The board of [state] with the [gap] closed by pushing out what is in the way for it, and those that were pushed out laid anew, if
     * need be by pushing out others.
     */
    private fun forced(state: Standing, site: Site, gap: Gap, variant: Int, random: Random): Try {
        val force = Force(scope)
        val area = areaOf(site)
        val fineness = FINENESS[variant % FINENESS.size]
        var now = Try(state.book)
        var best: Try? = null
        var net = gap.from.node.net
        repeat(MOST_PUSHES) {
            val pushed = Pass(now.book, scope.task(listOf(net), area, fineness, care = 2 + variant).forcing(force), stop, random).run()
            pushed.facts.board.items.changesSince(now.book.facts.board.items) { _, _, item -> if (item != null) force.note(item.id) }
            val open = openIn(area, pushed, scope.nets)
            now = Try(Pass(pushed, scope.task(open, area, fineness, care = 2 + variant), stop, random).run())
            if (best.let { it == null || now.gaps < it.gaps }) best = now
            if (now.gaps < state.gaps.size || stop.isUp()) return now
            net = openIn(area, now.book, open).randomOrNull(random) ?: return now
        }
        return checkNotNull(best)
    }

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

    /** The board of [state] with what was laid at [site] taken up again, and laid anew together with what was missing there. */
    private fun relaid(state: Standing, site: Site, attempt: Int, random: Random): Try {
        val nets = HashSet<Int>()
        for (gap in state.gaps) if (gap.box in site.outer) nets += gap.from.node.net
        val bare = state.book.facts.board.edited {
            state.book.facts.view.forEach { item ->
                val track = item.item as? TrackSegment
                val isWhole = item.box in site.outer
                val isIn = (isWhole || track != null) && site.inner.any { it.intersects(item.box) }
                if (isIn && scope.isOurs(item)) {
                    remove(item.key.handle)
                    nets += item.net
                    if (!isWhole && track != null) for (rest in track.outside(site.outer)) add(rest.copy(id = Uuid.random(random)))
                }
            }
        }
        val area = areaOf(site)
        val task = scope.task(nets.sorted(), area, FINENESS[attempt % FINENESS.size], care = 2 + attempt).feeding(state.starved)
        return Try(Pass(state.book.after(bare), task, stop, random).run())
    }

    companion object {
        /** How much worse a change may make it at first. */
        private const val MOST_HARM = 6

        /** How fine the lattices of successive attempts are. */
        val FINENESS = listOf(4, 2, 5)

        /** How many places are laid anew at the same time at least, or ways tried for one. */
        private const val MOST_TRIES = 4

        /** Of so many attempts one lays whole places anew, and the others push out what is in the way. */
        const val FORCE_CYCLE = 3

        /** How far around a gap others are pushed about, and how often. */
        private const val FORCE_REACH = 4_000_000
        private const val MOST_PUSHES = 8

        /** Of joints longer than so many times the reach only the ends are cleared. */
        private const val LONG = 8

        /** How many times as large as two sites the one made of them is at most. */
        private const val MOST_WASTE = 1.0
    }
}
