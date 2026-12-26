package dittotrace.board.lengths

import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TrackArc
import dittotrace.board.Via
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.connectivity.Node
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleSettings
import dittotrace.board.rules.TuningProfile
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.copperStack
import kotlin.math.truncate

/** Measures ways on the board of [facts]. */
class RouteMeter(private val facts: BoardFacts, private val settings: RuleSettings) {
    private val board get() = facts.board
    private val connectivity: Connectivity by lazy(LazyThreadSafetyMode.PUBLICATION) { facts.connectivity.value }
    private val profiles = settings.tuningProfiles.associateBy { it.name }

    internal val copper: LayerSet get() = board.layers.enabled.copper

    /** What the nets of a class are tuned to, where they are. */
    fun profileOf(net: Int): TuningProfile? = facts.netClass(net).values.tuningProfile.takeIf { it.isNotEmpty() }?.let(profiles::get)

    /** The way through [item], or null where signals do not go through it. */
    fun partOf(item: PlacedItem): RoutePart? = when (item) {
        is TrackItem -> when (val track = item.item) {
            is TrackArc -> RoutePart.Tracks(Polyline().also { it.add(Arc(track.start, track.mid, track.end, track.width)) }, track.layer)
            else -> RoutePart.Tracks(Polyline(listOf(track.start, track.end)), track.layer)
        }
        is ViaItem -> passage(item)
        is PadItem -> RoutePart.Landing(item.placed, item.key)
        else -> null
    }

    /** The way through a via goes between the outermost layers where tracks meet it. */
    private fun passage(item: ViaItem): RoutePart.Passage {
        val joined = board.layers.enabled.copperStack().filter { layer -> connectivity.isJoined(item.key, layer) { it is Node.TrackNode } }
        val first = joined.firstOrNull() ?: item.item.first
        val last = joined.drop(1).lastOrNull() ?: item.item.last
        return RoutePart.Passage(item.item, first, last, item.key)
    }

    /** How far it is from one layer to another; nothing where the settings say that heights do not count. */
    fun height(from: Layer, to: Layer): Int = if (settings.countsViaHeight) board.stackup.distance(from, to) else 0

    /** What [parts] come to, each as it is, for a net that is tuned to [profile]. */
    fun measure(parts: List<RoutePart>, profile: TuningProfile?): RouteLength {
        var sum = RouteLength()
        for (part in parts) sum += measure(part, profile)
        return sum
    }

    private fun measure(part: RoutePart, profile: TuningProfile?): RouteLength = when (part) {
        is RoutePart.Tracks -> {
            val length = part.line.length.toDouble()
            val delay = profile?.layers?.find { it.layer == part.layer }?.delay ?: 0
            RouteLength(tracks = length, trackDelay = truncate(delay * (length / MILLIMETRE)))
        }
        is RoutePart.Passage -> RouteLength(
            vias = height(part.first, part.last).toDouble(),
            viaDelay = if (profile != null && settings.countsViaHeight) viaDelay(part, profile) else 0.0,
            viaCount = 1,
        )
        is RoutePart.Landing -> RouteLength(
            inParts = part.pad.pad.lengthInPart.toDouble(),
            delayInParts = if (profile == null) 0.0 else part.pad.pad.delayInPart.toDouble(),
        )
    }

    private fun viaDelay(part: RoutePart.Passage, profile: TuningProfile): Double {
        if (!profile.isInTime) return 0.0
        val own = profile.viaDelays.find {
            isSamePair(it.first, it.last, part.first, part.last) && isSamePair(it.viaFirst, it.viaLast, part.via.first, part.via.last)
        }
        return own?.delay?.toDouble() ?: truncate(profile.viaDelay * (height(part.first, part.last) / MILLIMETRE))
    }

    private fun isSamePair(a: Layer, b: Layer, c: Layer, d: Layer) = (a == c && b == d) || (a == d && b == c)

    /**
     * [parts] as a signal goes through them: tracks joined where two and no more meet, led straight to the middle of the pads and
     * vias they end in, and vias only as deep as the tracks at them ask for.
     */
    fun joined(parts: List<RoutePart>): List<RoutePart> = RouteJoiner(parts, connectivity, facts.view, settings.maxError).joined()

    /** What [parts] come to where they are [joined]. */
    fun measureJoined(parts: List<RoutePart>, profile: TuningProfile?): RouteLength = measure(joined(parts), profile)

    /** What all there is of [net] on the board comes to. */
    fun netLength(net: Int): RouteLength {
        val keys = connectivity.wiring(net).clusters.flatMap { it.nodes }.map(Node::key).distinct()
        return measureJoined(keys.mapNotNull { key -> facts.view[key]?.let(::partOf) }, profileOf(net))
    }

    /** The way from [layer], where a track begins, to the pad it begins at, where the pad is not on that layer. */
    fun hiddenPassage(pad: Pad, layer: Layer, profile: TuningProfile?): RouteLength {
        if (layer in pad.layers || !settings.countsViaHeight) return RouteLength()
        val padLayer = if (Layer.FRONT_COPPER in pad.layers) Layer.FRONT_COPPER else Layer.BACK_COPPER
        val via = Via(Uuid.NIL, Point.ZERO, PadStack(PadShape(PadShape.Kind.CIRCLE, Point.ZERO)))
        return measure(RoutePart.Passage(via, layer, padLayer), profile)
    }

    /** The length of track on [layer] that delays a signal by [delay], or null where the net is not tuned by time there. */
    fun lengthForDelay(delay: Double, layer: Layer, profile: TuningProfile): Double? {
        val perMillimetre = profile.layers.find { it.layer == layer }?.delay ?: 0
        return if (perMillimetre > 0) truncate(delay / perMillimetre * MILLIMETRE) else null
    }

    internal companion object {
        const val MILLIMETRE = 1e6
    }
}
