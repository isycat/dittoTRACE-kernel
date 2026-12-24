package dittotrace.board

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid

/** What joins pads: tracks and vias. */
sealed interface Conductor : NetItem

/** A track on one layer, from [start] to [end]. */
sealed interface Track :
    Conductor,
    LayerItem {
    val start: Point
    val end: Point
    val width: Int
    val hasMaskOpening: Boolean
    val maskMargin: Int?

    override val layers: LayerSet get() = layersWithMask(layer, hasMaskOpening)
}

/** A straight piece of a track. */
data class TrackSegment(
    override val id: Uuid,
    override val start: Point,
    override val end: Point,
    override val width: Int,
    override val layer: Layer,
    override val net: Int = Nets.NONE,
    override val hasMaskOpening: Boolean = false,
    override val maskMargin: Int? = null,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : Track

/** A piece of a track that is an arc through [mid]. */
data class TrackArc(
    override val id: Uuid,
    override val start: Point,
    val mid: Point,
    override val end: Point,
    override val width: Int,
    override val layer: Layer,
    override val net: Int = Nets.NONE,
    override val hasMaskOpening: Boolean = false,
    override val maskMargin: Int? = null,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : Track

/** A plated hole that joins the layers from [first] to [last]. */
data class Via(
    override val id: Uuid,
    val at: Point,
    val stack: PadStack,
    val kind: Kind = Kind.THROUGH,
    val first: Layer = Layer.FRONT_COPPER,
    val last: Layer = Layer.BACK_COPPER,
    override val net: Int = Nets.NONE,
    /** Whether the via keeps its net whatever it touches. */
    val isFree: Boolean = false,
    /** Layers where a zone needs the ring of the via though nothing else there does. Null where no zone was filled yet. */
    val zoneLayers: LayerSet? = null,
    val teardrops: TeardropStyle = TeardropStyle.DEFAULT,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : Conductor {
    enum class Kind { THROUGH, BLIND, BURIED, MICRO }

    /** The copper layers of a board of any number of them that the via is on, and the masks it is open to by its own word. */
    override val layers: LayerSet by lazy(LazyThreadSafetyMode.PUBLICATION) { layersWith(ViaFinish()) }

    /** The layers of the via on a board that finishes its vias as [usual] says. */
    fun layersWith(usual: ViaFinish): LayerSet {
        val copper = LayerSet.of(LayerSet.ALL_COPPER.filter { isOn(it) })
        val front = if (first == Layer.FRONT_COPPER && !(stack.front.hasMask ?: usual.hasFrontMask)) copper + Layer.FRONT_MASK else copper
        return if (last == Layer.BACK_COPPER && !(stack.back.hasMask ?: usual.hasBackMask)) front + Layer.BACK_MASK else front
    }

    /** Whether the hole goes through [layer]. */
    fun isOn(layer: Layer): Boolean = layer.isCopper && depth(layer) in depth(first)..depth(last)

    fun width(layer: Layer = Layer.FRONT_COPPER): Int = stack.shape(layer).size.x

    val drill: Int get() = stack.drill?.size?.x ?: 0

    private fun depth(layer: Layer) = when (layer) {
        Layer.FRONT_COPPER -> 0
        Layer.BACK_COPPER -> Layer.MAX_COPPER
        else -> layer.copperOrdinal + 1
    }
}

/** How the join of a track with a pad or another track is widened. Ratios are to the size of the pad or the wider track. */
data class TeardropStyle(
    val isOn: Boolean = false,
    val lengthRatio: Double = 0.5,
    val longest: Int = 1_000_000,
    val widthRatio: Double = 1.0,
    val widest: Int = 2_000_000,
    val isCurved: Boolean = false,
    /** Tracks wider than this part of the pad get none. */
    val filterRatio: Double = 0.9,
    val spansTwoTracks: Boolean = true,
    /** Whether pads that a zone of their net covers get some too. */
    val isOnPadsInZones: Boolean = false,
) {
    companion object {
        val DEFAULT: TeardropStyle = TeardropStyle()
    }
}

/** The usual angle of the spokes that join a round pad to a zone, and any other. */
internal val ROUND_SPOKES: Angle = Angle.EIGHTH
internal val SQUARE_SPOKES: Angle = Angle.QUARTER
