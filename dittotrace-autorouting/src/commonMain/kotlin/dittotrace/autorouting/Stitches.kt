package dittotrace.autorouting

import dittotrace.board.BoardItem
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.connectivity.Cluster
import dittotrace.board.connectivity.Node
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.distanceTo
import dittotrace.model.Layer
import dittotrace.model.Severity
import dittotrace.model.Uuid
import dittotrace.routing.LayerRange
import dittotrace.routing.RoutedSegment
import dittotrace.routing.RoutedVia
import dittotrace.routing.RoutingBench
import dittotrace.routing.World
import dittotrace.routing.findObstacles
import dittotrace.routing.firstObstacle
import dittotrace.routing.isAtOwnPad
import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import kotlin.random.Random

/** Joins pieces of zones that tracks have cut off, each by a via to copper of its net on another layer. */
internal class Stitches(
    private val scope: Scope,
    private val stop: StopSign,
    private val random: Random,
    /** Lays elsewhere what had to give way to a via. */
    private val mended: (Standing) -> Standing,
) {
    private val force = Force(scope)
    private var tries = 0

    /** [state] with its zones as they were asked for, where as many pieces of them as can be are joined to the rest. */
    fun laid(state: Standing): Standing {
        var bare = state
        var best = stitchedAll(state)
        val rounds = when {
            scope.forbidsIslands -> MOST_ROUNDS
            scope.mindsIslands -> 1
            else -> 0
        }
        repeat(rounds) {
            bare = pushedIn(bare, looseIn(best)).takeIf { it !== bare } ?: return best
            val next = stitchedAll(bare)
            val rank = compareValuesBy(next, best, { it.wrong }, { it.misses }, { looseIn(it).values.sumOf { all -> all.size } })
            if (rank >= 0) return best
            best = next
        }
        return best
    }

    private fun stitchedAll(state: Standing): Standing {
        var now = state.after(scope.asAsked(state.book), isWhole = true)
        repeat(if (scope.mindsIslands) ROUNDS else 0) {
            val next = if (stop.isUp()) null else stitched(now)
            now = next ?: return now
        }
        return now
    }

    /** [state] with vias in the pieces that have room for one, or null where that is no good. */
    private fun stitched(state: Standing): Standing? {
        val loose = looseIn(state)
        if (loose.isEmpty()) return null
        val bench = RoutingBench(state.book)
        val sizes = SizeClasses(bench, state.book.facts, loose.keys.toList())
        val branch = bench.world.branch()
        var left = scope.mostVias - scope.oldVias - state.vias
        for ((net, islands) in loose) {
            val held = heldIn(state, net)
            val forms = generateSequence(sizes.of.getValue(net)) { it.narrow }.map { it.via }.toList()
            for (island in islands) {
                if (left <= 0) break
                val at = placesIn(island, held)
                val via =
                    at.firstNotNullOfOrNull { place -> forms.map { RoutedVia(place, it, net) }.firstOrNull(branch::hasRoomFor) } ?: continue
                branch.add(via)
                left--
            }
        }
        if (branch.added.isEmpty()) return null
        val known = state.book.facts.board.all<Via>().mapTo(HashSet()) { it.id }
        val vias = bench.boardWith(branch, random).all<Via>().filterNot { it.id in known }
        return with(state, vias).takeIf { it !== state }
    }

    /** [state] with those of [vias] that do no harm: one can cut the copper of another net in two. */
    private fun with(state: Standing, vias: List<Via>): Standing {
        if (vias.isEmpty() || stop.isUp()) return state
        val now = state.after(state.book.after(state.book.facts.board.edited { vias.forEach(::add) }))
        // Warnings are put up with, as a piece that is cut off is worse.
        if (now.wrong <= state.wrong) return now
        val half = vias.size / 2
        return if (half == 0) state else with(with(state, vias.take(half)), vias.drop(half))
    }

    /** The pieces of each net that join nothing in [state]. */
    private fun looseIn(state: Standing): Map<Int, List<Node.Island>> = scope.nets.associateWith { net ->
        islands(state, net) { it.isOrphaned }.filter { !it.isThieving }
    }.filterValues { it.isNotEmpty() }

    private fun heldIn(state: Standing, net: Int): List<Node.Island> = islands(state, net) { !it.isOrphaned }

    private inline fun islands(state: Standing, net: Int, which: (Cluster) -> Boolean): List<Node.Island> =
        state.book.facts.connectivity.value.wiring(net).clusters.filter(which).flatMap { it.nodes }.filterIsInstance<Node.Island>()

    /** [state] with vias in the pieces that are [loose], where the tracks in the way of them can go elsewhere. */
    private fun pushedIn(state: Standing, loose: Map<Int, List<Node.Island>>): Standing {
        val pushes = loose.flatMap { (net, islands) -> islands.map { net to it } }
        val randoms = List(pushes.size) { Random(random.nextInt()) }
        val ways = mapInParallel(pushes.size) { i ->
            pushesFor(state, pushes[i].first, pushes[i].second, randoms[i])
        }.filter { it.isNotEmpty() }
        val left = maxOf(scope.mostVias - scope.oldVias - state.vias, 0)
        tries = 0
        return joined(state, ways.take(left))
    }

    /** [state] with one of each of [ways] done. Most find their place at once, so all are tried together first, and then fewer. */
    private fun joined(state: Standing, ways: List<List<Push>>): Standing {
        val needed = ways.filter { it.first().isNeeded(state) }
        if (needed.isEmpty() || stop.isUp() || tries++ == MOST_TRIES) return state
        together(state, needed)?.let { return it }
        val half = needed.size / 2
        val others = if (half == 0 && scope.forbidsIslands) needed.single().drop(1) else emptyList()
        return when {
            half > 0 -> joined(joined(state, needed.take(half)), needed.drop(half))
            others.isEmpty() -> state
            else -> joined(state, listOf(others))
        }
    }

    /**
     * An [item] at a place on a piece on [layer] that joins nothing, and the handles of what is in the way of it. It is a via to other
     * copper of its net, or else a short track, which is laid on from there like any other one.
     */
    private class Push(val item: BoardItem, val net: Int, val at: Point, val layer: Layer, val blockers: Set<Int>)

    private fun Push.isNeeded(state: Standing): Boolean = islands(state, net) { it.isOrphaned }.any { it.layer == layer && it.covers(at) }

    /** [state] with one of each of [ways] done, or null where that makes anything worse. */
    private fun together(state: Standing, ways: List<List<Push>>): Standing? {
        var left = ways
        repeat(MOST_PUSHES) {
            val bare = state.pushed(left.map { it.first() })
            val places = bare.faults.filter { it.severity == Severity.ERROR }.map { it.at }
            val next = left.map { way -> if (places.any { it.distanceTo(way.first().at) < NEAR }) way.drop(1) else way }
            if (next == left) return mended(bare).takeIf { it.isNoWorseThan(state) }
            left = next.filter { it.isNotEmpty() }
        }
        return null
    }

    private fun Standing.isNoWorseThan(other: Standing): Boolean = wrong <= other.wrong && misses <= other.misses

    /** This with all [pushes] done, and nothing of what is in their way. */
    private fun Standing.pushed(pushes: List<Push>): Standing {
        val items = book.facts.board.items
        val board = book.facts.board.edited {
            pushes.flatMapTo(HashSet()) { it.blockers }.forEach { if (items.find(it) != null) remove(it) }
            pushes.forEach { add(it.item) }
        }
        return after(book.after(board))
    }

    /** The ways to get a via of [net] into [island], the one with the least in its way first. */
    private fun pushesFor(state: Standing, net: Int, island: Node.Island, random: Random): List<Push> {
        val bench = RoutingBench(state.book, island.box)
        val form = generateSequence(SizeClasses(bench, state.book.facts, listOf(net)).of.getValue(net)) { it.narrow }.last().via
        val ways = placesIn(island, heldIn(state, net)).mapNotNull { at ->
            val via = RoutedVia(at, form, net)
            val blockers = if (bench.world.isAtOwnPad(via, Surveyor.PAD_TO_VIA)) null else blockersOf(bench.world, via)
            blockers?.let { via to it }
        }
        val known = state.book.facts.board.handles
        return ways.sortedBy { it.second.size }.distinctBy { it.second }.take(MOST_PUSHES).map { (via, blockers) ->
            val branch = bench.world.branch()
            branch.add(via)
            Push(bench.boardWith(branch, random).all<Via>().first { it.id !in known }, net, via.at, island.layer, blockers)
        }.toList() + listOfNotNull(if (scope.forbidsIslands) startIn(island, bench, net, random) else null)
    }

    /** A short track on [island], or null where there is no room for one. */
    private fun startIn(island: Node.Island, bench: RoutingBench, net: Int, random: Random): Push? {
        val layer = bench.rules.numbers.number(island.layer)
        val sizes = generateSequence(SizeClasses(bench, bench.rules.book.facts, listOf(net)).of.getValue(net)) { it.narrow }.last()
        val width = sizes.widths[layer]
        fun ends(at: Point) = at to at + Point(START, 0)
        fun hasRoomFor(ends: Pair<Point, Point>): Boolean {
            val track = RoutedSegment(Segment(ends.first, ends.second), width, LayerRange.of(layer), net)
            return bench.world.firstObstacle(track) == null
        }
        val place = placesOn(island).filter { at -> ends(at).toList().all { island.covers(it) } }
            .firstOrNull { at -> hasRoomFor(ends(at)) }
            ?: return null
        val (start, end) = ends(place)
        return Push(TrackSegment(Uuid.random(random), start, end, width, island.layer, net), net, start, island.layer, emptySet())
    }

    /** The handles of the tracks and vias that are in the way of [via] in [world], or null where something else is, or what has its length. */
    private fun blockersOf(world: World, via: RoutedVia): Set<Int>? = world.findObstacles(via).map { obstacle ->
        force.yielding(obstacle.item)?.takeIf { it.net !in scope.withLengths }?.parent?.key?.handle ?: return null
    }.toSet()

    /** The places on [island] where one of [held] is on another layer. */
    private fun placesIn(island: Node.Island, held: List<Node.Island>): Sequence<Point> {
        val others = held.filter { it.layer != island.layer && it.box.intersects(island.box) }
        return placesOn(island).filter { at -> others.any { it.covers(at) } }
    }

    private fun placesOn(island: Node.Island): Sequence<Point> {
        val box = island.box
        val step = maxOf(maxOf(box.width, box.height).toInt() / MOST_STEPS, LEAST_STEP)
        val rows = (box.top + step / 2..box.bottom step step).asSequence()
        val places = rows.flatMap { y -> (box.left + step / 2..box.right step step).asSequence().map { x -> Point(x, y) } }
        return places.filter { at -> scope.options.area?.contains(at) != false && island.covers(at) }
    }

    private val Standing.wrong: Int get() = gaps.size + errors

    private companion object {
        /** How often others go elsewhere for pieces that are loose, as they can cut off others there. */
        const val MOST_ROUNDS = 3

        /** A piece can be joined to one that was loose itself before. */
        const val ROUNDS = 2

        /** How many places are tried along each side of a piece at most, and how far apart they are at least. */
        const val MOST_STEPS = 40
        const val LEAST_STEP = 100_000

        /** How long a track is that is laid on from a piece, in nanometres. */
        const val START = 100_000

        /** How often others are made to give way to vias. */
        const val MOST_TRIES = 8

        /** How many places are tried for a via that others have to give way to. */
        const val MOST_PUSHES = 6

        /** A fault this near to a via, in nanometres, is taken to come from it. */
        const val NEAR = 1_000_000
    }
}

private fun World.hasRoomFor(via: RoutedVia): Boolean = firstObstacle(via) == null && !isAtOwnPad(via, Surveyor.PAD_TO_VIA)
