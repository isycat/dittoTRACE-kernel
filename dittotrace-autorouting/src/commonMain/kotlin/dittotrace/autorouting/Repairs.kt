package dittotrace.autorouting

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.intersection
import dittotrace.model.Table
import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import kotlin.random.Random

/** Makes a board better bit by bit: a change is only kept where less is missing or wrong after it. */
internal class Repairs(private val scope: Scope, private val stop: StopSign, private val random: Random) {
    /** A place that is to be mended: what is laid in [inner] is taken up again, and nothing is laid out of [area]. */
    private class Site(val inner: List<Box>, val reach: Int) {
        val outer: Box = inner.reduce(Box::merged).inflated(reach)
        val area: Box = outer.inflated(reach / 2)
    }

    /** [state] with what is missing laid beside all that is there, as far as that goes. */
    fun added(state: Standing, task: Task): Standing =
        if (state.score == 0) state else better(state, Pass(state.book, task.feeding(state.starved), stop, random).run())

    /** Mends each place where something is missing or wrong, those that are far enough from each other at the same time. */
    fun around(state: Standing, reach: Int, fineness: Int, attempt: Int): Standing {
        var now = state
        var left = sites(state, reach)
        while (left.isNotEmpty() && !stop.isUp()) {
            val batch = ArrayList<Site>()
            for (site in left) if (batch.none { it.area.intersects(site.area) }) batch += site
            left = left - batch.toSet()
            now = mended(now, batch, fineness, attempt)
        }
        return now
    }

    private fun mended(state: Standing, sites: List<Site>, fineness: Int, attempt: Int): Standing {
        val seeds = List(sites.size) { random.nextInt() }
        val before = state.book.facts.board
        val books = mapInParallel(sites.size) { i -> relaid(state, sites[i], fineness, attempt, Random(seeds[i])) }
        val changes = books.zip(sites).filter { (book, site) -> isPromising(state, book, site) }.map { (book, _) -> Change(before, book) }
        if (changes.isEmpty()) return state
        val all = better(state, state.book.after(before.edited { changes.forEach { it.applyTo(this) } }))
        if (all !== state || changes.size == 1) return all
        // One of them may spoil it for the others.
        return changes.fold(state) { now, change ->
            better(now, now.book.after(now.book.facts.board.edited { change.applyTo(this) }))
        }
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

    /** Whether [book] may turn out better than [state], as far as that can be told before zones are filled. */
    private fun isPromising(state: Standing, book: RuleBook, site: Site): Boolean {
        val wiring = book.facts.connectivity.value
        val now = scope.nets.sumOf { wiring.wiring(it).gaps.size }
        val hasFaults = state.faults.any { Box(it.at.x, it.at.y, it.at.x, it.at.y) in site.outer }
        return if (hasFaults || Tuning["even", 1.0] > 0) now <= state.gaps.size else now < state.gaps.size
    }

    private fun better(before: Standing, book: RuleBook): Standing {
        val now = before.after(book)
        return if (now.score < before.score + Tuning["even", 1.0]) now else before
    }

    /** The places around what is missing or wrong. Those that meet are one where that is not much larger. */
    private fun sites(state: Standing, reach: Int): List<Site> {
        val all = state.gaps.mapTo(ArrayList()) { gap ->
            val box = boxOf(gap.from.at, gap.to.at)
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

    private fun boxOf(a: Point, b: Point) = Box(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))

    /** The board of [state] with what was laid at [site] taken up again, and laid anew together with what was missing there. */
    private fun relaid(state: Standing, site: Site, fineness: Int, attempt: Int, random: Random): RuleBook {
        val nets = HashSet<Int>()
        for (gap in state.gaps) if (boxOf(gap.from.at, gap.to.at) in site.outer) nets += gap.from.node.net
        val bare = state.book.facts.board.edited {
            state.book.facts.view.forEach { item ->
                if (site.inner.any { it.intersects(item.box) } && item.box in site.outer && scope.isOurs(item)) {
                    remove(item.key.handle)
                    nets += item.net
                }
            }
        }
        val area = scope.options.area?.let { site.area.intersection(it) } ?: site.area
        val task = scope.task(nets.sorted(), area, fineness, care = 2 + attempt).feeding(state.starved)
        return Pass(state.book.after(bare), task, stop, random).run()
    }

    private companion object {
        /** Of joints longer than so many times the reach only the ends are cleared. */
        const val LONG = 8

        /** How many times as large as two sites the one made of them is at most. */
        const val MOST_WASTE = 1.0
    }
}
