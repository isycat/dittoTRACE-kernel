package dittotrace.routing

import dittotrace.geometry.Point

/** Something that moves what is on the board already, with the pointer. */
interface Drag {
    /** Takes hold of [items] at [at]. Whether that is possible. */
    fun start(at: Point, items: List<RoutedItem>): Boolean

    /** Takes to [to] what is held. Whether it can be there. */
    fun move(to: Point): Boolean

    /** The world to keep if all stays where it is now, or null where it can not. With [isForced] it may break rules. */
    fun result(isForced: Boolean = false): World?

    /** The world with all that is dragged and what it moves. */
    val world: World

    /** What is dragged, as it is in [world]. */
    val dragged: List<RoutedItem>
    val nets: List<Int> get() = emptyList()
}

internal fun World.hasCollision(items: List<RoutedItem>): Boolean = items.any { firstObstacle(it) != null }

/** Takes the pieces of [line] out as far as they are there. [line] keeps its links. */
internal fun World.takeOut(line: Line) {
    for (piece in line.links) if (!isGone(piece)) remove(piece)
}

/** A copy that is not linked to anything. */
internal fun Line.loose(): Line = copy().also { it.clearLinks() }

/** [line] led around everything in the shortest way, or null where that gets longer than [mostGrowth] times its length. */
internal fun World.shortestWay(line: Line, settings: RoutingSettings, mostGrowth: Double, clustersOwnNet: Boolean): Line? {
    val walkaround = Walkaround(this, settings.walkaroundSteps)
    walkaround.mostGrowth = mostGrowth
    walkaround.clustersOwnNet = clustersOwnNet
    val walk = walkaround.route(line, listOf(Walkaround.Way.SHORTEST)).getValue(Walkaround.Way.SHORTEST)
    return if (walk.state == Walkaround.State.DONE) walk.line else null
}
