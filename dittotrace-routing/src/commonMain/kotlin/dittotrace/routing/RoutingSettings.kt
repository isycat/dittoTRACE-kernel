package dittotrace.routing

import dittotrace.geometry.CornerMode
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What becomes of things in the way of a route. */
enum class RouteMode {
    /** They stay, and the route can go over them. */
    MARK_OBSTACLES,

    /** They move away as far as they can. */
    SHOVE,

    /** The route goes around them. */
    WALK_AROUND,
}

/** How much is done to make routes simpler. */
enum class OptimizerEffort { LOW, MEDIUM, FULL }

/** How the person who routes wants it done. */
data class RoutingSettings(
    val mode: RouteMode = RouteMode.WALK_AROUND,
    val effort: OptimizerEffort = OptimizerEffort.MEDIUM,
    /** Whether a new track takes the place of an old one that joins the same things. */
    val removesLoops: Boolean = true,
    /** Whether tracks leave pads the way that suits the shape of the pad. */
    val usesSmartPads: Boolean = true,
    val shovesVias: Boolean = true,
    val suggestsFinish: Boolean = false,
    val startsDiagonal: Boolean = false,
    val shoveSteps: Int = 250,
    val walkaroundSteps: Int = 40,
    /** Whether a shoved line may land on the far side of a thing that stays. */
    val jumpsOverObstacles: Boolean = false,
    val smoothsDragged: Boolean = true,
    val optimizesWholeDraggedTrack: Boolean = false,
    /** Whether a route that breaks rules can be kept, in [RouteMode.MARK_OBSTACLES]. */
    val keepsViolations: Boolean = false,
    val isFreeAngle: Boolean = false,
    val cornerMode: CornerMode = CornerMode.MITERED_45,
    /** Whether the way a track leaves its start follows the way of the pointer. */
    val hasAutoPosture: Boolean = true,
    /** Whether a click keeps all of the route up to the pointer, and not all but the last piece. */
    val fixesAllSegments: Boolean = true,
    /** How many times longer than the direct way a route around things may be before it goes only near the pointer. */
    val mostWalkaroundHugging: Double = 1.5,
    /** How far apart two tracks of a pair may be, in gaps, to be found as one. */
    val pairPickupRatio: Double = 2.5,
    val pairAngleTolerance: Double = 0.05,
    val widthsToMiter: Double = 3.0,
    val viaPushSteps: Int = 40,
    /** Whether dragging one line of a pair takes the other along. */
    val keepsPairsTogether: Boolean = true,
    /** Whether a dragged track turns by an eighth only. */
    val dragsWideCorners: Boolean = false,
    /** How far apart tracks are that are spread. */
    val spreadDistance: Int = 0,
    /** How long things are moved out of the way at one go. When that is over, the route stays as it was before. */
    val shoveTime: Duration = 1.seconds,
    /** Whether a track that is too wide for a pad is narrow there, and only there. */
    val narrowsAtPads: Boolean = false,
) {
    val allowsViolations: Boolean get() = mode == RouteMode.MARK_OBSTACLES && keepsViolations

    /** Whether tracks and vias in the way are pushed aside. Locked ones never are. */
    val pushes: Boolean get() = mode == RouteMode.SHOVE

    /** The same with tracks pushing each other aside, or without: then they do what [otherwise] says. */
    fun withPush(isOn: Boolean, otherwise: RouteMode = RouteMode.WALK_AROUND): RoutingSettings =
        if (isOn) copy(mode = RouteMode.SHOVE) else copy(mode = if (pushes) otherwise else mode)

    val followsPointer: Boolean get() = mode != RouteMode.MARK_OBSTACLES
}
