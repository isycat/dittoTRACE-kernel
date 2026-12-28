package dittotrace.routing

import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.distanceTo
import dittotrace.geometry.simplify

/** A straight track with turns in it, and what has to make way for them. */
class Turns(val line: Line, val gain: Long, val pushed: Set<RoutedItem>)

/** Puts turns into straight tracks of [world] that are to be longer. Things that [canGo] says so of do not hinder them. */
class TurnMaker(private val world: World, private val canGo: (RoutedItem) -> Boolean = { false }) {
    /**
     * [track] with turns that make it as much longer as [by] says, or by as much as there is room for. Null where there is none.
     * The turns reach out by [reach] nanometres at most.
     */
    fun of(track: RoutedSegment, by: Long, reach: Int): Turns? {
        val room = Room(track, reach)
        val turns = MeanderedLine(room, track.width)
        turns.meander(track.segment, isMirrored = false)
        if (!turns.hasTurns) return null
        turns.tune(by)
        val path = turns.path().also { it.simplify(0) }
        val gain = path.length - track.segment.length
        val line = Line(path, track.width, track.layers, track.net)
        val inWay = room.inWay(line)
        return if (gain > 0 && inWay.all(canGo)) Turns(line, gain, inWay) else null
    }

    private inner class Room(private val track: RoutedSegment, reach: Int) : MeanderHost {
        override val clearance = world.rules.limits(RoutingConstraint.CLEARANCE, track, null, track.layers.start)?.least ?: track.width
        private val pitch = maxOf(WIDTHS_APART * track.width, track.width + clearance)
        override var settings = MeanderSettings(
            leastAmplitude = pitch + track.width,
            mostAmplitude = maxOf(reach, pitch + track.width),
            spacing = pitch,
            step = maxOf(pitch / 2, reach / MOST_STEPS),
            isRounded = false,
            cornerPercent = 100,
        )

        /**
         * All things of others that [line] would be too near to. Each piece of it is asked about by itself, as rules can hold for what is in
         * an area, where some of them are and others not.
         */
        fun inWay(line: Line): Set<RoutedItem> = LinkedHashSet<RoutedItem>().also { found ->
            for (i in 0 until line.path.segmentCount) {
                world.findObstacles(RoutedSegment.of(line, line.path.segment(i))).mapTo(found) { it.item }
            }
        }

        override fun fits(shape: MeanderShape): Boolean {
            val line = Line(shape.paths[0], track.width, track.layers, track.net)
            val others = ObstacleSearch(limit = 1, filter = { item, _ -> !canGo(item) })
            return world.firstObstacle(line, others) == null && isOffOwn(shape.paths[0])
        }

        /** Whether what of [path] is off the straight track keeps away from other things of the net, which would cut it short. */
        private fun isOffOwn(path: Polyline): Boolean {
            val own = ObstacleSearch(
                ignoresOwnNet = false,
                limit = 1,
                filter = { item, _ -> item.net == track.net && item !== track && (item as? Hole)?.owner == null },
                clearance = { _, _ -> pitch - track.width },
                overridesExempt = true,
            )
            return (0 until path.segmentCount).none { i ->
                val side = path.segment(i)
                val isOff = listOf(side.a, side.b).any { track.segment.nearestPoint(it).distanceTo(it) > track.width }
                isOff && world.firstObstacle(RoutedSegment(side, track.width, track.layers, track.net), own) != null
            }
        }
    }

    private companion object {
        /** How far the middles of two turns are apart, in widths of the track, so that signals do not jump over. */
        const val WIDTHS_APART = 3
        const val MOST_STEPS = 12
    }
}
