package dittotrace.routing

import dittotrace.board.Board
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.distanceTo
import dittotrace.geometry.last

/** The [board] with short tracks to vias, and the pads that there was [noRoom] for. */
class FanOutResult(val board: Board, val noRoom: List<PlacedItem>)

/**
 * Leads each pad of [items], pads and footprints, that is on one layer and has no track yet, to a via beside it, so that it can be gone
 * on with from any layer. Pads that are left without room are tried first in another round.
 */
fun Router.fanOut(items: List<PlacedItem>, choices: SizeChoices = SizeChoices()): FanOutResult {
    stop()
    val groups = items.groupBy { it as? FootprintItem ?: it.parent }.map { (part, picked) ->
        val pads = (if (part != null && part in picked) part.parts else picked).mapNotNull { itemOf(it) as? Solid }
        val whole = part?.parts.orEmpty().mapNotNull { itemOf(it) as? Solid }.ifEmpty { pads }
        pads.filter(::needsFanOut) to centerOf(whole)
    }
    val stubs = groups.flatMap { (pads, center) ->
        pads.map { pad ->
            val layer = pad.layers.start
            Stub(pad, center, layer, sizes(choices, pad, numbers.layer(layer), pad.at))
        }
    }
    val (branch, failed) = FanOut(world, stubs).run()
    if (branch.added.isNotEmpty()) sync(book.after(RouteCommit(board, branch, numbers, random).board()))
    return FanOutResult(board, failed.mapNotNull { it.pad.parent })
}

private fun Router.needsFanOut(pad: Solid): Boolean = pad.net > 0 && pad.isRoutable && pad.layers.start == pad.layers.end &&
    world.joint(pad.at, pad)?.links.orEmpty().none { it is LinkedItem }

private fun centerOf(pads: List<Solid>): Point {
    val boxes = pads.map { it.at }.ifEmpty { listOf(Point.ZERO) }
    return Point((boxes.minOf { it.x } / 2 + boxes.maxOf { it.x } / 2), (boxes.minOf { it.y } / 2 + boxes.maxOf { it.y } / 2))
}

/** A pad that is to get a via, and the [center] of its part, away from which it is led. */
internal class Stub(val pad: Solid, val center: Point, val layer: Int, val sizes: RouteSizes)

/** Finds the shortest ways from pads to vias of their own. */
internal class FanOut(private val board: World, private val stubs: List<Stub>) {
    /** A way straight ahead for [exit] and then on by [rest], both in steps, turned by [turn] eighths. */
    private class Form(val way: Direction, val exit: Int, val turn: Int, val rest: Int) {
        val end: Point = way.step * exit + way.turned(turn).step * rest
        val length: Double = exit * way.stride + rest * way.turned(turn).stride
    }

    /** The world with the vias of the best round, and the pads that got none in that. */
    fun run(): Pair<World, List<Stub>> {
        var order = stubs
        var best: Pair<World, List<Stub>>? = null
        repeat(ROUNDS) {
            val branch = board.branch()
            val failed = order.filterNot { !board.isStopped && branch.lead(it) }
            if (failed.size < (best?.second?.size ?: Int.MAX_VALUE)) best = branch to failed
            if (failed.isEmpty() || board.isStopped) return checkNotNull(best)
            order = failed + order.filter { it !in failed }
        }
        return checkNotNull(best)
    }

    private fun World.lead(stub: Stub): Boolean {
        val pad = stub.pad
        val size = stub.sizes.via.diameters.max()
        val step = (size + stub.sizes.clearance) / STEPS_PER_VIA
        val outward = pad.at - stub.center
        val shape = pad.shape(stub.layer) ?: return false
        val track = FORMS.sortedBy { it.length * step + size * (1 - it.end.along(outward)) }.firstNotNullOfOrNull { form ->
            val end = pad.at + form.end * step
            if (shape.distanceTo(end) < size / 2) return@firstNotNullOfOrNull null
            val path = Polyline(listOf(pad.at))
            if (form.exit > 0) path.add(pad.at + form.way.step * (form.exit * step))
            path.add(end)
            Line(path, stub.sizes.trackWidth, LayerRange.of(stub.layer), pad.net).takeIf { isFree(it, stub.sizes.via) }
        } ?: return false
        add(track)
        add(RoutedVia(track.path.last(), stub.sizes.via, pad.net))
        return true
    }

    private fun World.isFree(track: Line, via: ViaForm): Boolean {
        val whole = track.copy().also { it.appendVia(RoutedVia(track.path.last(), via, track.net)) }
        return firstObstacle(whole) == null
    }

    /** The cosine of the angle between the two. */
    private fun Point.along(other: Point): Double {
        val lengths = length.toDouble() * other.length
        return if (lengths == 0.0) 0.0 else dot(other) / lengths
    }

    private companion object {
        const val ROUNDS = 4
        const val STEPS_PER_VIA = 4
        const val LONGEST_EXIT = 12
        const val LONGEST_REST = 12

        val FORMS: List<Form> = Direction.entries.flatMap { way ->
            val straight = (1..LONGEST_EXIT).map { Form(way, it, 0, 0) }
            straight + (1..LONGEST_EXIT / 2).flatMap { exit ->
                listOf(-1, 1).flatMap { turn -> (1..LONGEST_REST).map { Form(way, exit, turn, it) } }
            }
        }
    }
}
