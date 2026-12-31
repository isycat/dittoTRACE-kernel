package dittotrace.board

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.LayerSet
import dittotrace.model.Uuid

/** A place of a footprint where a part is joined to the board, or a hole. [angle] is from that of the footprint. */
data class Pad(
    override val id: Uuid,
    val number: String,
    val kind: Kind,
    val at: Point,
    val stack: PadStack,
    override val layers: LayerSet,
    val angle: Angle = Angle.ZERO,
    override val net: Int = Nets.NONE,
    val role: Role? = null,
    val terminal: Terminal? = null,
    /** The name and the type of the pin the pad is for. */
    val pinName: String = "",
    val pinType: String = "",
    /** How much further, and how many attoseconds longer, a signal goes inside the part. */
    val lengthInPart: Int = 0,
    val delayInPart: Int = 0,
    val maskMargin: Int? = null,
    val pasteMargin: Int? = null,
    val pasteMarginRatio: Double? = null,
    val clearance: Int? = null,
    /** Whether zones keep off the hull of a custom shape, and not off the shape itself. */
    val isHullInZones: Boolean = false,
    /** Layers where a zone needs the ring of the pad though nothing else there does. Null where no zone was filled yet. */
    val zoneLayers: LayerSet? = null,
    val teardrops: TeardropStyle = TeardropStyle.DEFAULT,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : NetItem {
    /** What a pad is soldered with. One of [HOLE] is a hole without copper on its wall. */
    enum class Kind { PLATED_HOLE, SURFACE, EDGE_CONNECTOR, NOT_PART, HOLE }

    enum class Role { BGA, GLOBAL_FIDUCIAL, LOCAL_FIDUCIAL, TEST_POINT, HEAT_SINK, CASTELLATED, MECHANICAL, PRESS_FIT }

    /** Which way current goes through the pad in a simulation of the board. */
    enum class Terminal { SOURCE, SINK }

    val hasHole: Boolean get() = stack.drill != null

    /** A pad without copper is only an opening in the paste or the mask. */
    val isAperture: Boolean get() = kind != Kind.HOLE && layers.copper.isEmpty()
    val canHaveNumber: Boolean get() = kind != Kind.HOLE && !isAperture
}
