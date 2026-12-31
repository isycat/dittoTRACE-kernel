package dittotrace.autorouting

import dittotrace.board.BoardLayers
import dittotrace.board.TrackSegment
import dittotrace.board.checks.LimitedRoute
import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.distanceTo
import dittotrace.geometry.intersection
import dittotrace.maths.rounded
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.copperStack
import dittotrace.routing.LayerRange
import dittotrace.routing.RoutedSegment
import dittotrace.routing.RoutingBench
import dittotrace.routing.firstObstacle
import dittotrace.work.StopSign
import kotlin.math.sqrt
import kotlin.random.Random

/** Lays nets whose tracks are not as long as rules want them some other way, where others go out of their way if need be. */
internal class Detours(private val scope: Scope, private val stop: StopSign) {
    /** A route that is to be laid anew in [area], on a [bare] board without it. */
    private class Errand(val net: Int, val bare: RuleBook, val area: Box, val old: List<TrackSegment>, val length: Double?)

    /** A state with [net] laid another way than in [before], a different one for each [number], and what was pushed out laid beside it. */
    fun laid(before: LengthTry, net: Int, number: Int, random: Random): LengthTry {
        val effort = Effort(Repairs.FINENESS[number % Repairs.FINENESS.size], care = 2 + number)
        val errand = errandFor(before, net)
        val through = if (number % 2 == 0) withStop(errand, random) else null
        val layers = if (number % 2 == 1) layersFor(before.book, number / 2) else null
        val force = Force(scope, before.pricesOf { random.nextInt(GRUDGE) })
        val task = scope.task(listOf(net), errand.area, effort.fineness, effort.care).forcing(force, layers)
        val pushed = before.later(Pass(through ?: errand.bare, task, stop, random).run())
        val rest = scope.task(pushed.open.keys, areaOf(pushed), effort.fineness, effort.care)
        return before.later(Pass(pushed.book, rest, stop, random).run())
    }

    /** [now] with what [laid] pushed out for [net] laid beside it, as far as there is room. */
    fun settled(now: LengthTry, net: Int, random: Random): LengthTry {
        val gaps = scope.nets.associateWith { now.book.boxesOfGaps(it) }.filterValues { it.isNotEmpty() }
        if (gaps.isEmpty()) return now
        val own = buildList { now.book.facts.view.forEach { if (it.net == net) add(it.box) } }
        val area = (gaps.values.flatten() + own).reduce(Box::merged).inflated(ROOM)
        return now.later(Pass(now.book, scope.task(gaps.keys, inScope(area), fineness = FINE, care = 2), stop, random).run())
    }

    private fun errandFor(before: LengthTry, net: Int): Errand {
        val routes = before.off.filter { it.net == net }
        val items = if (net in before.open) before.looseOf(net) else routes.flatMap { it.items }
        val area = items.map { it.box } + before.book.boxesOfGaps(net)
        val gone = items.filter { scope.isOurs(it) }.distinctBy { it.key }
        val bare = before.book.after(before.book.facts.board.edited { gone.forEach { remove(it.key.handle) } })
        val short = routes.singleOrNull()?.takeIf { it.isTooShort && !it.isTime && net !in before.open }
        return Errand(net, bare, inScope(area.reduce(Box::merged).inflated(ROOM)), gone.mapNotNull { it.item as? TrackSegment }, short?.aim)
    }

    /** About how long this is to be, with something left for turns. */
    private val LimitedRoute.aim: Double get() = (if (most == Double.MAX_VALUE) least else (least + most) / 2) * SHARE_OF_WAY

    /**
     * The board of [errand] with a short track at a place aside, which the net has to go through and which makes its way about as long as
     * it is to be. Null where it would hardly be longer, or no such place is free.
     */
    private fun withStop(errand: Errand, random: Random): RuleBook? {
        val gap = errand.bare.facts.connectivity.value.wiring(errand.net).gaps.singleOrNull() ?: return null
        val length = errand.length?.takeIf { it >= gap.length * LEAST_DETOUR && errand.old.isNotEmpty() } ?: return null
        // With a longer way than that both ends would be nearer to each other than to the place.
        val sum = minOf(length, gap.length * MOST_DETOUR)
        val bench = RoutingBench(errand.bare, errand.area)
        repeat(PLACES) {
            val share = SHARES.start + random.nextDouble() * (SHARES.endInclusive - SHARES.start)
            val at = aside(gap.from.at, gap.to.at, sum * share, sum * (1 - share))[random.nextInt(2)]
            val like = errand.old.random(random)
            val track = like.copy(id = Uuid.random(random), start = at, end = at + Point(STOP, 0))
            val layers = LayerRange.of(bench.rules.numbers.number(like.layer))
            val line = RoutedSegment(Segment(track.start, track.end), track.width, layers, track.net)
            val isFree = track.start in errand.area && track.end in errand.area && bench.world.firstObstacle(line) == null
            if (isFree) return errand.bare.after(errand.bare.facts.board.edited { add(track) })
        }
        return null
    }

    /** The places that are so far from [a] and so far from [b], one on each side of the line between them. */
    private fun aside(a: Point, b: Point, fromA: Double, fromB: Double): List<Point> {
        val whole = a.distanceTo(b)
        val along = (whole * whole + fromA * fromA - fromB * fromB) / (2 * whole)
        val across = sqrt(maxOf(0.0, fromA * fromA - along * along))
        val x = (b.x - a.x) / whole
        val y = (b.y - a.y) / whole
        return listOf(across, -across).map { a + Point((x * along - y * it).rounded(), (y * along + x * it).rounded()) }
    }

    /** Where something of the nets is open, with room around it. */
    private fun areaOf(now: LengthTry): Box {
        val ends = now.open.keys.flatMap { now.book.boxesOfGaps(it) }
        return inScope(if (ends.isEmpty()) Box.EMPTY else ends.reduce(Box::merged).inflated(ROOM))
    }

    private fun RuleBook.boxesOfGaps(net: Int): List<Box> =
        facts.connectivity.value.wiring(net).gaps.flatMap { listOf(it.from.at, it.to.at) }.map { Box(it.x, it.y, it.x, it.y) }

    private fun inScope(area: Box): Box = scope.options.area?.let { if (area.isEmpty) it else area.intersection(it) } ?: area

    /** The outer layers and one of the others, another one for each [number], or null where there are no others. */
    private fun layersFor(book: RuleBook, number: Int): LayerSet? {
        val layers = book.facts.board.layers
        val usual = layers.enabled.copperStack().filter { layers.use(it) != BoardLayers.Use.POWER && it !in scope.planes }
        val inner = usual.drop(1).dropLast(1)
        return if (inner.isEmpty()) null else LayerSet.of(listOf(usual.first(), usual.last(), inner[number % inner.size]))
    }

    private companion object {
        /** How dear the tracks of these nets are at most to one of them that is laid anew. Each time it is another one that gives way. */
        const val GRUDGE = 200

        /** How far around what is wrong things are laid anew, in nanometres. */
        const val ROOM = 5_000_000

        /** How much of its length a net gets by going another way. The rest comes from corners and from turns. */
        const val SHARE_OF_WAY = 0.85

        /** By how much a way gets longer through a place aside, at least and at most. */
        const val LEAST_DETOUR = 1.1
        const val MOST_DETOUR = 1.8

        /** How much of the way is before that place. */
        val SHARES = 0.45..0.55

        /** How many places are tried, and how long the track there is, in nanometres. */
        const val PLACES = 40
        const val STOP = 200_000
        const val FINE = 4
    }
}
