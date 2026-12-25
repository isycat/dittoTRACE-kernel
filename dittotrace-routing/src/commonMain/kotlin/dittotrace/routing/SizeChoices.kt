package dittotrace.routing

import dittotrace.board.Via
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.distanceTo
import dittotrace.geometry.squaredDistanceTo
import kotlin.math.max

/** The sizes that the person who routes chose. Null leaves a size to the rules. */
data class SizeChoices(
    val trackWidth: Int? = null,
    val via: ViaSize? = null,
    val pair: PairSize? = null,
    /** Whether a route is as wide as the track it starts from, and a pair as far apart, whatever else is chosen. */
    val followsTrack: Boolean = true,
    val viaKind: Via.Kind = Via.Kind.THROUGH,
    /** The layers of vias, or null for those that go through the board. */
    val viaLayers: LayerRange? = null,
) {
    data class ViaSize(val diameter: Int, val drill: Int)

    data class PairSize(val width: Int, val gap: Int, val viaGap: Int = gap)
}

/** Finds the sizes for a route in [world] that starts at [place] on [layer], perhaps on [start]. */
internal class SizeFinder(
    private val world: World,
    private val rules: BoardRoutingRules,
    private val choices: SizeChoices,
    private val start: RoutedItem?,
    private val layer: Int,
    private val place: Point,
) {
    private val least = rules.book.settings.least
    private val net = start?.net ?: NoNet.LOOSE
    private val partner = rules.coupledNet(net) ?: NoNet.LOOSE
    private val at = start?.let(::nearerAnchor) ?: place
    private val viaLayers = choices.viaLayers ?: rules.numbers.all

    // Stand-ins for what is going to be routed.
    private val track = track(net)
    private val via = via(net)
    private val partnerTrack = track(partner)
    private val partnerVia = via(partner)

    private fun track(net: Int) = RoutedSegment(Segment(at, at), 0, LayerRange.of(layer), net)

    private fun via(net: Int) = RoutedVia(at, ViaForm(listOf(0), 0, viaLayers, kind = choices.viaKind), net)

    private fun nearerAnchor(item: RoutedItem): Point {
        val isSecond = item is RoutedSegment && place.distanceTo(item.segment.b) < place.distanceTo(item.segment.a)
        return item.anchor(if (isSecond) 1 else 0)
    }

    private fun wanted(constraint: RoutingConstraint, a: RoutedItem, b: RoutedItem? = null): Int =
        rules.limits(constraint, a, b, layer)?.let {
            val floor = it.least ?: 0
            max(floor, minOf(it.most ?: Int.MAX_VALUE, it.preferred ?: floor))
        } ?: 0

    private fun least(constraint: RoutingConstraint, a: RoutedItem, b: RoutedItem? = null, layer: Int = NO_LAYER): Int? =
        rules.limits(constraint, a, b, layer)?.let { it.least ?: 0 }

    fun sizes(): RouteSizes {
        val viaSize = choices.via ?: SizeChoices.ViaSize(
            max(least.viaDiameter, wanted(RoutingConstraint.VIA_DIAMETER, via)),
            max(least.hole, wanted(RoutingConstraint.VIA_HOLE, via)),
        )
        val pair = pairSize()
        val holeToHole = least(RoutingConstraint.HOLE_TO_HOLE, via, via) ?: least.holeToHole
        val copperToHole = listOf(RoutingConstraint.HOLE_CLEARANCE, RoutingConstraint.PHYSICAL_HOLE_CLEARANCE).maxOf {
            max(least(it, via, partnerVia) ?: 0, least(it, partnerVia, via) ?: 0)
        }
        return RouteSizes(
            (if (choices.followsTrack) start?.let(::widthOf) else null)
                ?: max(least.trackWidth, choices.trackWidth ?: wanted(RoutingConstraint.WIDTH, track)),
            isTrackWidthChosen = !choices.followsTrack,
            least.trackWidth,
            ViaForm(listOf(viaSize.diameter), viaSize.drill, viaLayers, kind = choices.viaKind),
            pair.width,
            pair.gap,
            pair.viaGap,
            max(least.clearance, least(RoutingConstraint.CLEARANCE, track, layer = layer) ?: 0),
            least.clearance,
            holeToHole,
            max(least(RoutingConstraint.HOLE_TO_HOLE, via, partnerVia) ?: 0, holeToHole),
            max(least.holeClearance, copperToHole),
        )
    }

    private fun pairSize(): SizeChoices.PairSize {
        choices.pair?.let { return it }
        val gapByRules = wanted(RoutingConstraint.PAIR_GAP, track, partnerTrack)
        val known = if (choices.followsTrack) start?.let(world::pairOf) else null
        val clearance = max(least.clearance, least(RoutingConstraint.CLEARANCE, via, partnerVia, layer) ?: 0)
        return SizeChoices.PairSize(
            known?.let { (start as LinkedItem).width } ?: max(least.trackWidth, wanted(RoutingConstraint.WIDTH, track, partnerTrack)),
            maxOf(least.clearance, gapByRules, known?.usualGap() ?: 0),
            max(clearance, gapByRules),
        )
    }

    /** The width of the track that [item] is, or that joins it on [layer] in the direction of [place]. */
    private fun widthOf(item: RoutedItem): Int? {
        if (item is LinkedItem && item.isOf(Kinds.TRACK)) return item.width
        val at = when (item) {
            is RoutedVia -> item.at
            is Solid -> item.at
            else -> return null
        }
        val joined = world.joint(at, item)?.links.orEmpty().filterIsInstance<LinkedItem>().filter { it.isOf(Kinds.TRACK) }
        val towards = joined.filter { layer in it.layers }.minByOrNull { piece ->
            val far = if (piece.anchor(0).squaredDistanceTo(at) >
                piece.anchor(1).squaredDistanceTo(at)
            ) {
                piece.anchor(0)
            } else {
                piece.anchor(1)
            }
            far.squaredDistanceTo(place)
        }
        return towards?.width ?: joined.minOfOrNull { it.width }
    }

    private companion object {
        const val NO_LAYER = -1
    }
}
