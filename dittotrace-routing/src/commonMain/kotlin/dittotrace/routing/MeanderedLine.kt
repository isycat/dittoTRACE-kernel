package dittotrace.routing

import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.collides
import dittotrace.geometry.contains
import dittotrace.geometry.distanceTo
import dittotrace.geometry.isNearlyParallelTo
import dittotrace.geometry.last
import dittotrace.geometry.resized
import dittotrace.routing.MeanderShape.Kind
import kotlin.math.abs

/** A track, or both tracks of a pair where [isDual], cut into turns and the corners between them. */
internal class MeanderedLine(
    private val host: MeanderHost,
    private val width: Int,
    private val isDual: Boolean = false,
    private val offset: Int = 0,
) {
    private val shapes = ArrayList<MeanderShape>()

    /** Where the last shape ends on the track as it was. */
    private var last = Point.ZERO
    private val step get() = host.settings.step

    private fun newShape() = MeanderShape(host, width, isDual, offset)

    /** Where the track, or the [second] of a pair, is so far. */
    fun end(second: Boolean): Point? = shapes.lastOrNull()?.let { it.paths[if (second) 1 else 0].last() }

    fun addCorner(first: Point, second: Point = first) = keep(Polyline(listOf(first)), Polyline(listOf(second)))

    /** Goes along [first], and along [second] with the other track of a pair. */
    fun keep(first: Polyline, second: Polyline = first) {
        shapes += newShape().also { it.keep(first, second) }
        last = first.last()
    }

    private fun add(shape: MeanderShape) {
        shapes += shape
        last = shape.base.b
    }

    /** Puts as many turns as there is room for in the straight side [along], the first on the side that [isMirrored] says. */
    fun meander(along: Segment, isMirrored: Boolean) = Run(along, isMirrored).go()

    private inner class Run(private val along: Segment, private var side: Boolean) {
        private val whole = along.a.distanceTo(along.b)

        /** Whether the next turn goes on from the one before. */
        private var isTurning = false
        private var hasStarted = false
        private val left get() = whole - along.a.distanceTo(last)

        fun go() {
            if (!isDual) addCorner(along.a)
            last = along.a
            while (left >= step) if (!turn()) break
            if (!isDual) addCorner(along.b)
        }

        /** Adds a turn, or moves on where none fits. Whether to go on. */
        private fun turn(): Boolean {
            val shape = newShape()
            val left = left
            val goesBothWays = !host.settings.isSingleSided
            val spacing = shape.spacing
            when {
                goesBothWays && left > 3.0 * spacing -> when {
                    isTurning -> goOn(shape)
                    !start(shape) && !single(shape) -> return skip()
                }
                goesBothWays && hasStarted -> {
                    if (shape.fit(Kind.FINISH, along, last, side)) add(shape)
                    return false
                }
                isTurning || left <= 2.0 * spacing || !single(shape) -> return skip()
            }
            return true
        }

        private fun start(shape: MeanderShape): Boolean {
            val fitting = listOf(side, !side).firstOrNull { shape.fitBefore(Kind.TURN, Kind.START, along, last, it) } ?: return false
            if (!hasStarted && fitting != side) turnFirstSide()
            isTurning = true
            add(shape)
            side = !fitting
            hasStarted = true
            return true
        }

        private fun goOn(shape: MeanderShape) {
            if (shape.fitBefore(Kind.FINISH, Kind.TURN, along, last, side)) {
                add(shape)
                side = !side
                hasStarted = true
            } else {
                shape.fit(Kind.FINISH, along, last, side)
                hasStarted = false
                add(shape)
                isTurning = false
            }
        }

        private fun single(shape: MeanderShape): Boolean {
            if (shape.fit(Kind.SINGLE, along, last, side)) {
                add(shape)
            } else {
                if (host.settings.isSingleSided || !shape.fit(Kind.SINGLE, along, last, !side)) return false
                if (!hasStarted) turnFirstSide()
                add(shape)
                side = !side
            }
            hasStarted = false
            return true
        }

        private fun turnFirstSide() {
            host.settings = host.settings.copy(firstSide = host.settings.firstSide.opposite)
        }

        /** Leaves a part of the track as it is. Whether there is more of it. */
        private fun skip(): Boolean {
            if (left < step || isDual) return false
            val next = last + (along.b - along.a).resized(newShape().spacing + step)
            if (!along.contains(next)) return false
            addCorner(next)
            return true
        }
    }

    /** Whether [shape] keeps clear of the turns of the other sides. */
    fun hasRoomFor(shape: MeanderShape, clearance: Int): Boolean {
        val path = shape.paths[0]
        val reach = path.box.inflated(clearance)
        return shapes.all { other ->
            val near = other.paths[0]
            !other.isTurn || shape.base.isNearlyParallelTo(other.base) || !near.box.intersects(reach) ||
                (0 until near.segmentCount).none { path.collides(near.segment(it), clearance) }
        }
    }

    /** Makes the turns smaller, and leaves out the last ones, so that all together make the track [wanted] longer. */
    fun tune(wanted: Long) {
        leaveOutBeyond(wanted)
        val turns = shapes.filter { it.isTurn }
        var tooMuch = turns.sumOf { it.gain } - wanted
        if (tooMuch < 0) return
        for ((i, turn) in turns.withIndex()) {
            val before = turn.length
            val least = turn.leastAmplitude
            val amplitude = maxOf(least, amplitudeFor(turn, before - tooMuch / (turns.size - i), least))
            turn.fixedBase = turn.baseLength
            turn.resize(amplitude)
            tooMuch -= before - turn.length
        }
    }

    private fun leaveOutBeyond(wanted: Long) {
        var most = 0L
        var least = 0L
        var isDone = false
        for (shape in shapes) {
            if (shape.kind == Kind.CORNER) continue
            val lastKind = if (shape.kind == Kind.START || shape.kind == Kind.SINGLE) Kind.SINGLE else Kind.FINISH
            val asLast = shape.copy()
            asLast.kind = lastKind
            asLast.rebuild()
            if (most + asLast.gain > wanted) {
                if (isDone) {
                    shape.empty()
                } else {
                    shape.kind = lastKind
                    shape.rebuild()
                    if (lastKind == Kind.SINGLE && least + shape.leastGain() >= wanted) shape.empty()
                    isDone = true
                }
            }
            most += shape.gain
            least += shape.leastGain()
        }
    }

    /** The amplitude from [least] up with which [turn] gets [length] long, or 0. */
    private fun amplitudeFor(turn: MeanderShape, length: Long, least: Int): Int {
        val trial = turn.copy()
        trial.fixedBase = turn.baseLength
        fun lengthAt(amplitude: Int): Long {
            trial.resize(amplitude)
            return trial.length
        }
        val guess = turn.amplitude - (turn.length - length) / 2
        if (guess in least..turn.amplitude && abs(lengthAt(least) - length) < TOLERANCE) return guess.toInt()

        fun search(from: Int, to: Int): Int {
            if (from == to) return to
            val short = lengthAt(from) - length
            val long = lengthAt(to) - length
            if (short > 0 || long < 0) return 0
            if (abs(short) < TOLERANCE || abs(long) < TOLERANCE) return if (abs(short) < abs(long)) from else to
            val middle = (from + to) / 2
            return search(from, middle).takeIf { it != 0 } ?: search(middle, to)
        }
        return search(least, turn.amplitude)
    }

    /** The whole of a track with its turns: the first, or the [second] of a pair. */
    fun path(second: Boolean = false): Polyline {
        val path = Polyline()
        for (shape in shapes) if (shape.kind != Kind.EMPTY) path.add(shape.paths[if (second) 1 else 0])
        return path
    }

    val hasTurns: Boolean get() = shapes.any { it.isTurn }

    private companion object {
        /** How exactly a turn is made as long as wanted. */
        const val TOLERANCE = 20
    }
}
