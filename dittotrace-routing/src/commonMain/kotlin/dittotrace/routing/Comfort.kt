package dittotrace.routing

import dittotrace.geometry.Box
import dittotrace.geometry.Contact
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.distanceTo
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Says how good a place in [world] is for a track or a via: what comes nearer to it than is comfortable, though the rules allow it, has a
 * price, as has each corner and each bit of length. All prices are lengths in nanometres that would be as bad.
 */
internal class Comfort(
    private val world: World,
    /** Whether tracks that go the same way are best right beside each other, and not apart. */
    private val keepsBundles: Boolean,
) {
    /** Something near, which has to be at a distance of [needed] and is better [spare] farther off. */
    private class Neighbour(val shape: Shape, val box: Box, val needed: Int, val spare: Int, val isEdge: Boolean) {
        /** What it costs to have only so much [left] of what is spare. */
        fun price(left: Int): Double {
            val share = 1 - left.coerceAtLeast(0).toDouble() / spare
            return if (isEdge) EDGE_WEIGHT * share * share * share else WEIGHT * share * share
        }

        /** How much is left of what is spare where that costs [price]. */
        fun leftFor(price: Double): Int = (spare * (1 - if (isEdge) cbrt(price / EDGE_WEIGHT) else sqrt(price / WEIGHT))).toInt()
    }

    private val near = ArrayList<Neighbour>()

    /** Those of them that are tracks which go the same way. */
    private val mates = ArrayList<Neighbour>()
    private val contact = Contact()

    /** What [segment] costs, a piece of a track like [like]; [NEVER] where something is too near or it is more than [most]. */
    fun priceOf(segment: Segment, like: Line, most: Double = NEVER): Double {
        val probe = RoutedSegment(segment, like.width, like.layers, like.net)
        find(probe, like.layers.start)
        val length = segment.a.distanceTo(segment.b)
        val count = ceil(length / BIT).toInt().coerceAtLeast(1)
        val half = like.width / 2
        val each = length / count
        var price = length
        forEachPlace(segment, count) { at ->
            val here = priceAt(at, half)
            if (here == NEVER || price > most) return NEVER
            price += (here + aloneAt(at, half)) * each
        }
        return price
    }

    /** Which parts of [segment] are too near to something for comfort: from where to where along it, as shares of its length. */
    fun tightParts(segment: Segment, like: Line): List<ClosedFloatingPointRange<Double>> {
        find(RoutedSegment(segment, like.width, like.layers, like.net), like.layers.start)
        val count = ceil(segment.a.distanceTo(segment.b) / BIT).toInt().coerceAtLeast(1)
        val parts = ArrayList<ClosedFloatingPointRange<Double>>()
        var i = 0
        var from = -1
        forEachPlace(segment, count) { at ->
            val isTight = priceAt(at, like.width / 2) > TIGHT
            if (isTight && from < 0) from = i
            if (!isTight && from >= 0) {
                parts += from.toDouble() / count..i.toDouble() / count
                from = -1
            }
            i++
        }
        if (from >= 0) parts += from.toDouble() / count..1.0
        return parts
    }

    /** What [via] costs where it is. */
    fun priceOf(via: RoutedVia): Double {
        var most = 0.0
        for (layer in via.layers.start..via.layers.end) {
            find(via, layer)
            most = maxOf(most, priceAt(via.at, via.diameter(layer) / 2))
        }
        return if (most == NEVER) NEVER else most * VIA_LENGTH
    }

    private inline fun forEachPlace(segment: Segment, count: Int, action: (Point) -> Unit) {
        val way = segment.b - segment.a
        for (i in 0 until count) {
            val share = (i + HALF) / count
            action(segment.a + Point((way.x * share).toInt(), (way.y * share).toInt()))
        }
    }

    private fun find(probe: RoutedItem, layer: Int) {
        near.clear()
        mates.clear()
        val on = LayerRange.of(layer)
        world.near(world.boxOf(probe).inflated(EDGE_SPARE), on) { item ->
            if (!item.isVirtual && (item.net != probe.net || item.net == NoNet.NEVER)) {
                add(item, probe, layer)
                item.hole?.let { add(it, probe, layer) }
            }
            true
        }
    }

    private fun add(item: RoutedItem, probe: RoutedItem, layer: Int) {
        val shape = item.shape(layer) ?: return
        val needed = world.neededClearance(item, probe, ObstacleSearch.ALL)
        if (needed < 0) return
        // The cut is never quite where it is drawn, and what is near it can be laid bare or torn off.
        val isEdge = item.isEdge
        val isMate = keepsBundles && item is RoutedSegment && probe is RoutedSegment && item.isAlong(probe)
        val spare = when {
            isEdge -> EDGE_SPARE
            isMate -> NEXT_TO_NOTHING
            item is Hole && item.net <= 0 -> HOLE_SPARE
            else -> (needed * SPARE_SHARE).toInt().coerceIn(LEAST_SPARE, MOST_SPARE)
        }
        val box = shape.box
        if (box.inflated(needed + spare).intersects(world.boxOf(probe))) near += Neighbour(shape, box, needed, spare, isEdge)
        if (isMate && box.inflated(needed + MATE_SPARE).intersects(world.boxOf(probe))) {
            mates += Neighbour(shape, box, needed, MATE_SPARE, isEdge = false)
        }
    }

    /** What it costs a bit of a track that reaches [half] around [at] that no other one is right beside it, or how far that is off. */
    private fun aloneAt(at: Point, half: Int): Double {
        if (!keepsBundles) return 0.0
        var least = 1.0
        for (one in mates) {
            val reach = one.needed + half + one.spare
            if (!one.shape.collides(at, reach, contact)) continue
            least = minOf(least, (contact.distance - half - one.needed).coerceAtLeast(0).toDouble() / one.spare)
        }
        return least * ALONE
    }

    /** Whether it goes the same way as [other]. Such tracks are fine side by side. */
    private fun RoutedSegment.isAlong(other: RoutedSegment): Boolean =
        (segment.b - segment.a).cross(other.segment.b - other.segment.a) == 0L

    /** What a bit of copper that reaches [half] around [at] pays for each nanometre of it. */
    private fun priceAt(at: Point, half: Int): Double {
        var most = 0.0
        for (one in near) {
            // What is farther off than this costs no more than another one does already.
            val reach = one.needed + half + one.leftFor(most)
            val box = one.box
            val isOff = at.x < box.left - reach || at.x > box.right + reach || at.y < box.top - reach || at.y > box.bottom + reach
            if (reach <= 0 || isOff || !one.shape.collides(at, reach, contact)) continue
            val left = contact.distance - half - one.needed
            if (left < -SLACK) return NEVER
            most = maxOf(most, one.price(left))
        }
        return most
    }

    companion object {
        const val NEVER = Double.MAX_VALUE

        /** How far apart the places are that a track is looked at. */
        private const val BIT = 300_000.0
        private const val HALF = 0.5
        private const val NEXT_TO_NOTHING = 1
        private const val SLACK = 1_000
        private const val TIGHT = 0.05

        /** What a track costs on top, for each bit of it, that has no other one right beside it, and how far off one is of no use any more. */
        private const val ALONE = 0.3
        private const val MATE_SPARE = 200_000
        private const val EDGE_SPARE = 1_200_000
        private const val HOLE_SPARE = 400_000

        /** How much more than the rules ask for is comfortable, as a share of that. */
        private const val SPARE_SHARE = 1.5
        private const val LEAST_SPARE = 150_000
        private const val MOST_SPARE = 400_000

        /** How much longer a track may be, for each bit of it, to have no other thing as near as it may be, and the same for the edge. */
        private const val WEIGHT = 0.5
        private const val EDGE_WEIGHT = 1.0

        /** A via counts like so much of a track. */
        private const val VIA_LENGTH = 2_000_000.0

        /** What the corner from [a] over [b] to [c] costs. */
        fun priceOfCorner(a: Point, b: Point, c: Point): Double {
            val before = b - a
            val after = c - b
            val dot = before.dot(after)
            val isStraight = before.cross(after) == 0L
            return when {
                isStraight && dot > 0 -> 0.0
                dot > 0 && abs(before.cross(after)) <= dot * SLIGHTLY_MORE -> OBTUSE
                dot >= 0 -> RIGHT
                else -> SHARP
            }
        }

        private const val SLIGHTLY_MORE = 1.01
        private const val OBTUSE = 1_000_000.0
        private const val RIGHT = 2_000_000.0
        private const val SHARP = 5_000_000.0
    }
}
