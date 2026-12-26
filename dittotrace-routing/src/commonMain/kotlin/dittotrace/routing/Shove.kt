package dittotrace.routing

import dittotrace.board.rules.layers
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.looksLike

/**
 * Moves what is in the way of lines and vias that are put into a world, the heads. Each [run] starts from the result of the
 * one before as far as the heads still need it, so that what was moved goes back once there is room.
 */
class Shove(internal val root: World, internal var settings: RoutingSettings) {
    /** Whether the first, which is in the world, is in the way of the second. */
    var filter: ((RoutedItem, RoutedItem) -> Boolean)? = null
    var clearance: ((RoutedItem, RoutedItem) -> Int)? = null

    /** The world that no run goes back behind. */
    var keptWorld: World? = null

    private class Head(val line: Line?, var via: ViaHandle?, val to: Point, val policy: HeadPolicy) {
        var startVia = via
        var newLine: Line? = null
        var isChanged = false
    }

    internal class Layer(val world: World, val vias: List<ViaHandle?>, val area: Box?, var isLocked: Boolean)

    private var heads = ArrayList<Head>()
    internal val layers = ArrayList<Layer>()

    /** The world with the results of all runs, without the lines that are the heads. */
    var current: World = root
        internal set

    fun clearHeads() {
        heads = ArrayList()
    }

    /** Puts [line] in with the next run. It is not linked to anything. */
    fun add(line: Line, policy: HeadPolicy = HeadPolicy()) {
        heads += Head(line, null, Point.ZERO, policy)
    }

    /** Moves a via of the world to [to] with the next run. */
    fun add(via: ViaHandle, to: Point) {
        heads += Head(null, via, to, HeadPolicy())
    }

    /** Whether one of the heads came out other than it was put in. */
    val isAnyChanged: Boolean get() = heads.any { it.isChanged }

    fun isChanged(head: Int): Boolean = heads[head].isChanged

    /** What has become of the line that is the head, where something has. */
    fun line(head: Int): Line? = heads[head].newLine?.copy()?.also { it.clearLinks() }

    fun via(head: Int): ViaHandle? = heads[head].via

    /** Makes room for the heads. Where there is none, nothing changes and the answer is false. */
    fun run(): Boolean = root.watched(MoveWatch.SHOVE_SHARE, ::run)

    private fun run(tell: (Double) -> Unit): Boolean {
        for (head in heads) {
            head.isChanged = false
            head.newLine = null
        }
        val start = unwound()
        val world = start.branch()
        val run = ShoveRun(world, settings, filter, clearance, tell)
        for (head in heads) {
            world.clearRanks()
            if (run.put(head, world)) continue
            for (other in heads) {
                if (other.line == null) {
                    other.via = other.startVia
                    other.isChanged = true
                }
            }
            current = start
            return false
        }
        val area = union(layers.lastOrNull()?.area, run.area)
        run.optimize(area)
        for ((head, origin) in heads.zip(run.heads)) finish(head, origin)
        run.removeHeads()
        layers += Layer(world, heads.map { it.via }, area, isLocked = false)
        current = world
        return true
    }

    private fun ShoveRun.put(head: Head, world: World): Boolean {
        if (head.line != null) return pushHead(head.line.copy(), head.policy)
        return pushHead(head.via?.let(world::via) ?: return false, head.to)
    }

    private fun finish(head: Head, origin: Origin) {
        val new = origin.line
        val via = origin.via
        if (head.line == null) {
            if (via != null) {
                head.via = via.handle
                head.isChanged = true
            }
        } else if (new != null) {
            head.newLine = new
            head.isChanged = !new.path.looksLike(head.line.path)
        }
    }

    /** The world of the last run that the heads still need, without the results of the runs after it. */
    private fun unwound(): World {
        val moving = heads.mapNotNull { head -> head.line ?: head.via?.let(current::via) }
        while (layers.size > 1) {
            val last = layers.last()
            if (last.world === keptWorld || last.isLocked || moving.any { last.world.firstObstacle(it) != null }) break
            layers.removeLast()
        }
        val last = layers.lastOrNull() ?: return root
        for ((head, via) in heads.zip(last.vias)) {
            if (via == null) continue
            head.startVia = via
            head.via = via
            head.isChanged = true
        }
        return last.world
    }

    /** Keeps [world], and what was moved for it, until it is unlocked. */
    fun lock(world: World) {
        layers += Layer(world, emptyList(), null, isLocked = true)
    }

    fun unlock(world: World) {
        layers.find { it.world === world }?.isLocked = false
    }

    /** Drops [world] and the results of all runs after it. Whether [world] was there. */
    fun rewindTo(world: World): Boolean {
        val index = layers.indexOfFirst { it.world === world }
        if (index < 0) return false
        while (layers.size > index) layers.removeLast()
        current = layers.lastOrNull()?.world ?: root
        return true
    }
}

private fun union(a: Box?, b: Box?): Box? = if (a != null && b != null) a.merged(b) else a ?: b

/** Drops the results of all runs after the world that was locked last. Whether there is such a world. */
fun Shove.rewindToLock(): Boolean {
    if (layers.isEmpty()) return false
    while (layers.size > 1 && !layers.last().isLocked) layers.removeLast()
    current = layers.last().world
    return layers.last().isLocked
}

/** Drops the results of all runs after [world], or of all where that is not one that was locked. */
internal fun Shove.rewindBehind(world: World) {
    while (layers.isNotEmpty() && layers.last().world !== world) layers.removeLast()
    current = layers.lastOrNull()?.world ?: root
}
