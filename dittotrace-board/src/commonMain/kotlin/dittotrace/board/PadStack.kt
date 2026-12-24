package dittotrace.board

import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Layer

/** How a zone joins what is on its net. Null stands for what the footprint, the zone or the board says. */
enum class ZoneJoin { NONE, SPOKES, SOLID, SPOKES_FOR_HOLES }

/** The copper of a pad on one layer. */
data class PadShape(
    val kind: Kind = Kind.CIRCLE,
    val size: Point = Point(DEFAULT_SIZE, DEFAULT_SIZE),
    /** Where the middle of the shape is from the hole. */
    val offset: Point = Point.ZERO,
    /** How much longer one side of a trapezoid is than the other. */
    val delta: Point = Point.ZERO,
    /** The radius of round corners, by the shorter side. */
    val cornerRatio: Double = 0.25,
    /** The size of cut corners, by the shorter side. */
    val chamferRatio: Double = 0.2,
    val chamfered: Set<Corner> = emptySet(),
    /** What a custom shape is drawn on, a circle or a rectangle, and what is drawn there. */
    val anchor: Kind = Kind.CIRCLE,
    val primitives: List<PadPrimitive> = emptyList(),
    val clearance: Int? = null,
    val zoneJoin: ZoneJoin? = null,
    val thermalGap: Int? = null,
    val spokeWidth: Int? = null,
    /** Null stands for what suits the shape. */
    val ownSpokeAngle: Angle? = null,
) {
    enum class Kind { CIRCLE, RECTANGLE, OVAL, TRAPEZOID, ROUNDED_RECTANGLE, CHAMFERED_RECTANGLE, CUSTOM }

    enum class Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

    val isRound: Boolean get() = kind == Kind.CIRCLE || (kind == Kind.CUSTOM && anchor == Kind.CIRCLE)
    val usualSpokeAngle: Angle get() = if (isRound) ROUND_SPOKES else SQUARE_SPOKES
    val spokeAngle: Angle get() = ownSpokeAngle ?: usualSpokeAngle

    private companion object {
        const val DEFAULT_SIZE = 1_524_000
    }
}

/** A part of a custom pad. A guide is not copper: it says where spokes go, or how big the pad is taken to be. */
data class PadPrimitive(val figure: Figure, val width: Int = 0, val isFilled: Boolean = false, val isGuide: Boolean = false)

/** A hole from layer [first] to layer [last], a slot where [isSlot]. */
data class Drill(val size: Point, val isSlot: Boolean = false, val first: Layer = Layer.FRONT_COPPER, val last: Layer = Layer.BACK_COPPER)

/** How the mouth of a hole is widened. A measure of 0 is not said. */
data class HoleMouth(val isCone: Boolean, val size: Int = 0, val depth: Int = 0, val tenthDegrees: Int = 0)

/** What is done with a via or pad on one side of the board. Null stands for what the board says. */
data class SideFinish(
    val mouth: HoleMouth? = null,
    val hasMask: Boolean? = null,
    val isCovered: Boolean? = null,
    val isPlugged: Boolean? = null,
) {
    companion object {
        val DEFAULT: SideFinish = SideFinish()
    }
}

/** On which layers a hole keeps its ring where nothing joins it. */
enum class UnusedRings { KEEP, REMOVE, KEEP_ENDS, ONLY_ENDS }

/** The copper of a pad or via on all layers and its holes. */
data class PadStack(
    /** The shapes that differ: those of the front, of [INNER] layers and of the back, or of every layer. */
    val shapes: Map<Layer, PadShape>,
    val mode: Mode = Mode.SAME,
    val drill: Drill? = null,
    /** Wider holes from either side that take away the copper of the first. */
    val secondDrill: Drill? = null,
    val thirdDrill: Drill? = null,
    val front: SideFinish = SideFinish.DEFAULT,
    val back: SideFinish = SideFinish.DEFAULT,
    val isFilled: Boolean? = null,
    val isCapped: Boolean? = null,
    val unusedRings: UnusedRings = UnusedRings.KEEP,
) {
    constructor(shape: PadShape, drill: Drill? = null) : this(mapOf(Layer.FRONT_COPPER to shape), drill = drill)

    enum class Mode { SAME, FRONT_INNER_BACK, PER_LAYER }

    private val hash = listOf(shapes, mode, drill, secondDrill, thirdDrill, front, back, isFilled, isCapped, unusedRings).hashCode()

    val main: PadShape get() = shapes.getValue(Layer.FRONT_COPPER)

    /** The width of the widest hole, whichever side it is drilled from. */
    val widestHole: Int get() = maxOf(
        maxOf(drill?.size?.let { minOf(it.x, it.y) } ?: 0, secondDrill?.size?.x ?: 0, thirdDrill?.size?.x ?: 0),
        front.mouth?.size ?: 0,
        back.mouth?.size ?: 0,
    )

    /** The layer whose shape stands for that on [layer]. */
    fun shapeLayer(layer: Layer): Layer = when (mode) {
        Mode.SAME -> Layer.FRONT_COPPER

        Mode.FRONT_INNER_BACK -> when {
            layer.isInnerCopper -> INNER
            layer.isBack -> Layer.BACK_COPPER
            else -> Layer.FRONT_COPPER
        }

        Mode.PER_LAYER -> when {
            layer.isCopper && layer in shapes -> layer
            layer.isBack && Layer.BACK_COPPER in shapes -> Layer.BACK_COPPER
            else -> Layer.FRONT_COPPER
        }
    }

    fun shape(layer: Layer): PadShape = shapes[shapeLayer(layer)] ?: main

    /** Whether the ring on [layer] depends on what is joined there. */
    fun isRingOptional(layer: Layer): Boolean = when (unusedRings) {
        UnusedRings.KEEP -> false
        UnusedRings.REMOVE -> true
        UnusedRings.KEEP_ENDS, UnusedRings.ONLY_ENDS -> !isEnd(layer)
    }

    /** Whether the hole starts or ends at [layer]. */
    fun isEnd(layer: Layer): Boolean = layer == (drill?.first ?: Layer.FRONT_COPPER) || layer == (drill?.last ?: Layer.BACK_COPPER)

    fun withShapes(change: (PadShape) -> PadShape): PadStack = copy(shapes = shapes.mapValues { change(it.value) })

    override fun hashCode(): Int = hash

    companion object {
        /** Stands for all inner layers. */
        val INNER: Layer = Layer.IN_1
    }
}
