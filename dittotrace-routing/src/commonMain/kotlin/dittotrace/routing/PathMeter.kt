package dittotrace.routing

import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.Via
import dittotrace.board.connectivity.Node
import dittotrace.board.lengths.RouteLength
import dittotrace.board.lengths.RouteMeter
import dittotrace.board.lengths.RoutePart
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.TuningProfile
import dittotrace.board.view.PadItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.model.Layer
import dittotrace.model.Uuid

/** Measures what the router routes on the board of [book]. */
class PathMeter(private val book: RuleBook, private val numbers: BoardLayerNumbers) {
    private val facts = book.facts
    private val meter = RouteMeter(facts, book.settings)

    fun profile(net: Int): TuningProfile? = meter.profileOf(net)

    /** What [path] comes to, with the ways inside the parts it starts and ends in and the vias in their pads. */
    fun measure(path: TunedPath, profile: TuningProfile?): RouteLength {
        val items = path.items
        val parts = items.mapIndexedNotNull { i, item ->
            when (item) {
                is Line -> RoutePart.Tracks(item.path, layerOf(item))
                is RoutedVia -> {
                    val before = items.getOrNull(i - 1)?.layers?.start
                    val after = items.getOrNull(i + 1)?.layers?.start
                    if (before == null || after == null || before == after) null else passage(item, before, after)
                }
                else -> null
            }
        }
        return meter.measure(parts, profile) + end(path.start, items.firstOrNull(), profile) + end(path.end, items.lastOrNull(), profile)
    }

    private fun layerOf(item: RoutedItem): Layer = numbers.layer(item.layers.start)

    private fun passage(via: RoutedVia, first: Int, last: Int): RoutePart {
        val onBoard = (via.source as? ViaItem)?.item ?: Via(Uuid.NIL, via.at, PadStack(PadShape(PadShape.Kind.CIRCLE, Point.ZERO)))
        return RoutePart.Passage(onBoard, numbers.layer(first), numbers.layer(last))
    }

    private fun end(solid: Solid?, first: RoutedItem?, profile: TuningProfile?): RouteLength {
        val pad = solid?.parent as? PadItem ?: return RouteLength()
        val hidden = if (first is Line) meter.hiddenPassage(pad.item, layerOf(first), profile) else RouteLength()
        return hidden + meter.measure(listOf(RoutePart.Landing(pad.placed, pad.key)), profile)
    }

    /** What [path] on layer number [layer] comes to. */
    fun measure(path: Polyline, layer: Int, profile: TuningProfile?): RouteLength =
        meter.measure(listOf(RoutePart.Tracks(path, numbers.layer(layer))), profile)

    /** What all there is of [net] on the board comes to. */
    fun netLength(net: Int): RouteLength {
        val keys = facts.connectivity.value.wiring(net).clusters.flatMap { it.nodes }.map(Node::key).distinct()
        return meter.measureJoined(keys.mapNotNull { key -> facts.view[key]?.let(meter::partOf) }, meter.profileOf(net))
    }

    /** What the other nets of the net chain that all of [nets] are part of come to, or null where they are not in one. */
    fun restOfChain(nets: List<Int>): RouteLength? {
        val chain = nets.map { facts.board.nets[it].chain }.distinct().singleOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        return facts.board.nets.table.handles.filter { it !in nets && facts.board.nets[it].chain == chain }
            .fold(RouteLength()) { sum, net -> sum + netLength(net) }
    }

    /** The length of track on layer number [layer] with this delay, or null where [profile] does not say how fast signals are there. */
    fun lengthForDelay(delay: Long, layer: Int, profile: TuningProfile?): Long? =
        profile?.let { meter.lengthForDelay(delay.toDouble(), numbers.layer(layer), it) }?.toLong()
}
