package dittotrace.routing

import dittotrace.geometry.CompoundShape
import dittotrace.geometry.Corner
import dittotrace.geometry.Direction
import dittotrace.geometry.Disc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Rectangle
import dittotrace.geometry.Segment
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.add
import dittotrace.geometry.contains
import dittotrace.geometry.cornerTrace
import dittotrace.geometry.crosses
import dittotrace.geometry.isInLineWith
import dittotrace.geometry.isNearlyInLineWith
import dittotrace.geometry.last
import dittotrace.geometry.lineCrossing
import dittotrace.geometry.lineProjection
import dittotrace.geometry.resized
import dittotrace.geometry.reversed
import dittotrace.geometry.selfCrossing
import dittotrace.geometry.signedLineDistance
import dittotrace.geometry.simplifyOnce
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** Two places a gap apart where a pair can go through, perhaps with the ways that lead there. */
data class PairGate(
    val positive: Point,
    val negative: Point,
    val isDiagonal: Boolean,
    /** Of the gates that fit those of a higher priority are better. */
    val priority: Int = 0,
    /** The bits of the directions a pair may go on in; 0 allows all. */
    val directions: Int = 0,
    /** Whether a way of no direction may join here. */
    val allowsAnyStart: Boolean = false,
    val positiveEntry: Polyline? = null,
    val negativeEntry: Polyline? = null,
    val positiveWay: Direction? = null,
    val negativeWay: Direction? = null,
) {
    /** This gate moved on by [length] in its direction, both places on one line across it. */
    internal fun extended(length: Int): PairGate? {
        val way = positiveWay
        if (way == null || way != negativeWay || positiveEntry == null || negativeEntry == null) return null
        val step = way.step.resized(length)
        val across = way.turned(2).step
        var first = positive + step
        var second = negative + step
        val fromSecond = Segment(second, second + across)
        val fromFirst = Segment(first, first + across)
        if (fromSecond.signedLineDistance(first) < -BEHIND) {
            first = fromSecond.lineProjection(first)
        } else if (fromFirst.signedLineDistance(second) < -BEHIND) {
            second = fromFirst.lineProjection(second)
        }
        return copy(
            positive = first,
            negative = second,
            positiveEntry = positiveEntry.copy().also { it.add(first) },
            negativeEntry = negativeEntry.copy().also { it.add(second) },
        )
    }

    /** This gate after a turn by an eighth: the track on the outside goes on until both are as far apart as before. */
    internal fun turned(toLeft: Boolean, pitch: Int): PairGate? {
        val way = positiveWay
        if (way == null || negativeWay == null || positiveEntry == null || negativeEntry == null) return null
        val isInverted = Segment(negative, negative + way.step).side(positive) > 0
        val lead = (pitch.toDouble() * EIGHTH_TURN_LEAD).toInt() + 1
        val turn = if (toLeft == isInverted) 1 else -1
        val next = copy(
            isDiagonal = !isDiagonal,
            positiveWay = way.turned(turn),
            negativeWay = negativeWay.turned(turn),
            directions = way.turned(turn).bit,
        )
        return if (toLeft) {
            val led = negativeEntry.last() + negativeWay.step.resized(lead)
            next.copy(positive = positiveEntry.last(), negative = led, negativeEntry = negativeEntry.copy().also { it.add(led) })
        } else {
            val led = positiveEntry.last() + way.step.resized(lead)
            next.copy(positive = led, negative = negativeEntry.last(), positiveEntry = positiveEntry.copy().also { it.add(led) })
        }
    }

    private companion object {
        const val BEHIND = 10

        /** The tangent of a sixteenth of a turn. */
        const val EIGHTH_TURN_LEAD = 0.41421356237309503
    }
}

/** A way for both tracks between two gates. */
class PairFit(
    val entry: PairGate,
    val target: PairGate,
    val isDiagonal: Boolean,
    val positive: Polyline,
    val negative: Polyline,
    /** Which part of the way the tracks are coupled. */
    val coupledShare: Float,
) {
    val score: Int get() = entry.priority + target.priority
}

/** The gates around a place where a pair starts or ends. */
class PairGates(val form: PairForm, val fitsVias: Boolean = false) {
    private val found = ArrayList<PairGate>()
    val gates: List<PairGate> get() = found

    /** Adds [gate], and with [addsTurns] others behind it for a pair that turns there. */
    private fun add(gate: PairGate, addsTurns: Boolean = false) {
        found += gate
        if (!addsTurns) return
        val extension = (WIDTHS_BEFORE_TURN * form.width).toInt()
        gate.turned(true, form.pitch)?.let { left ->
            found += left
            left.extended(extension)?.let { far ->
                found += far
                far.turned(true, form.pitch)?.let { found += it }
            }
        }
        gate.turned(false, form.pitch)?.let { right ->
            found += right
            right.extended(extension)?.turned(false, form.pitch)?.let { found += it }
        }
    }

    /** Keeps the gates a pair can go on from in one of [directions]. */
    fun keepOnly(directions: Int) {
        found.removeAll { it.directions != 0 && it.directions and directions == 0 }
    }

    /** Gates around [cursor], in all directions. */
    fun addAround(cursor: Point) {
        val gap = if (fitsVias) form.viaGap + form.viaDiameter else form.pitch
        for (isDiagonal in listOf(false, true)) {
            for (i in 0 until 4) {
                val offset = if (isDiagonal) {
                    val half = (gap + 1) / 2 * (if (i % 2 == 1) -1 else 1)
                    if (i / 2 == 0) Point(half, 0) else Point(0, half)
                } else {
                    val corner = gapVector(Point(gap, gap), gap)
                    Point(if (i % 2 == 0) -corner.x else corner.x, if (i / 2 == 0) -corner.y else corner.y)
                }
                if (fitsVias) {
                    addGeneric(cursor + offset, cursor - offset, 0, buildsEntries = true, isForVias = true)
                } else {
                    val across = Direction.of(offset)?.turned(2)
                    val directions = across?.let { it.bit or it.opposite.bit } ?: 0
                    found += PairGate(cursor + offset, cursor - offset, isDiagonal, directions = directions)
                }
            }
        }
    }

    /** Gates in line with those of [entries] next to [cursor], of [priority]. */
    fun addInLineWith(entries: PairGates, cursor: Point, priority: Int) {
        for (gate in entries.gates) {
            val middle = (gate.positive + gate.negative) / 2
            val across = Segment(middle, middle + Point(1, 0)).lineProjection(cursor)
            val aslant = Segment(middle, middle + Point(1, 1)).lineProjection(cursor)
            val targets = PairGates(form, fitsVias)
            targets.addAround(if ((across - cursor).length < (aslant - cursor).length) across else aslant)
            targets.gates.mapTo(found) { it.copy(priority = priority) }
        }
    }

    /** Gates for a pair that starts at [ends]. */
    fun addFrom(ends: PairEnds, prefersDiagonal: Boolean) {
        val first = ends.positive
        val second = ends.negative
        if (first == null || second == null) return addGeneric(ends.positiveAt, ends.negativeAt, 0, buildsEntries = true)
        if (first.isOf(Kinds.TRACK) && second.isOf(Kinds.TRACK)) return addContinuation(ends, prefersDiagonal)
        if (!first.isOf(Kinds.SOLID or Kinds.VIA) || !second.isOf(Kinds.SOLID or Kinds.VIA)) return
        val shape = first.shape(-1) ?: return
        val threshold = (IN_LINE_SHARE * ends.leastSize).toInt()
        var straightFan = 0
        var diagonalFan = 0
        fun fanOutOf(width: Int, height: Int) {
            straightFan = (maxOf(width, height) + 1) * 3 / 2
            diagonalFan = abs(width - height)
        }
        when (shape) {
            is Disc -> return addGeneric(ends.positiveAt, ends.negativeAt, threshold, buildsEntries = true)

            is Rectangle -> fanOutOf(shape.size.x, shape.size.y)

            is ThickSegment -> {
                straightFan = shape.width + shape.segment.length
                diagonalFan = shape.segment.length
            }

            is SimplePolygon, is CompoundShape -> fanOutOf(shape.box.width.toInt(), shape.box.height.toInt())

            else -> Unit
        }
        if (isAligned(ends.positiveAt, ends.negativeAt)) addFans(ends.positiveAt, ends.negativeAt, straightFan, diagonalFan)
        addGeneric(ends.positiveAt, ends.negativeAt, threshold, buildsEntries = true)
    }

    /** Gates at the ends of tracks that lead away from both pads side by side and then towards each other. */
    private fun addFans(first: Point, second: Point, straightFan: Int, diagonalFan: Int) {
        val across = (first - second).perpendicular
        val narrowing = maxOf(0, (first - second).length - form.pitch)
        for ((k, fan) in listOf(straightFan, diagonalFan).withIndex()) {
            val way = gapVector(across, fan)
            val onward = gapVector(way, narrowing)
            val inward = gapVector(second - first, narrowing)
            for (sign in listOf(1, -1)) {
                val direction = Direction.of(way * sign)
                val gate = PairGate(
                    first + (way + onward) * sign + inward,
                    second + (way + onward) * sign - inward,
                    isDiagonal = false,
                    priority = FAN_PRIORITY - k,
                    directions = direction?.bit ?: 0,
                    positiveWay = direction,
                    negativeWay = direction,
                )
                val withEntries = gate.copy(
                    positiveEntry = polylineOf(first, first + way * sign, gate.positive),
                    negativeEntry = polylineOf(second, second + way * sign, gate.negative),
                )
                found += withEntries
                withEntries.extended(FAR)?.let { add(it, addsTurns = true) }
            }
        }
    }

    /** Gates for a pair that goes on from two tracks. */
    private fun addContinuation(ends: PairEnds, isDiagonal: Boolean) {
        found += PairGate(ends.positiveAt, ends.negativeAt, isDiagonal, priority = CONTINUATION_PRIORITY)
        val way = ends.positiveDirection
        if (way == null || way != ends.negativeDirection) return
        val first = segmentOf(ends.positive!!)
        val second = segmentOf(ends.negative!!)
        val across = way.turned(2).step
        fun lead(from: Point, to: Point, side: Segment, own: Segment): Polyline {
            val level = Segment(to, to + across).lineCrossing(side)
            return if (level != null && !own.contains(level)) polylineOf(from, level) else polylineOf(from)
        }
        val firstLead = lead(ends.positiveAt, ends.negativeAt, first, first)
        val secondLead = lead(ends.negativeAt, ends.positiveAt, second, second)
        val onward = PairGate(
            firstLead.last(),
            secondLead.last(),
            !isDiagonal,
            priority = CONTINUATION_PRIORITY,
            directions = way.bit,
            positiveEntry = firstLead,
            negativeEntry = secondLead,
            positiveWay = way,
            negativeWay = way,
        )
        add(onward, addsTurns = true)
        add(onward.copy(positiveWay = way.opposite, negativeWay = way.opposite), addsTurns = true)
    }

    private fun segmentOf(item: RoutedItem): Segment = if (item is RoutedSegment) item.segment else Segment(item.anchor(0), item.anchor(1))

    /** Gates where lines through [first] and [second], straight and diagonal, come together. */
    private fun addGeneric(first: Point, second: Point, inLineSlack: Int, buildsEntries: Boolean, isForVias: Boolean = false) {
        val pitch = form.pitch
        val offset = first - second
        val fallback = Direction.of(offset)?.turned(2)
        found += PairGate(
            first,
            second,
            isDiagonal = false,
            priority = -1,
            directions = fallback?.let { it.bit or it.opposite.bit } ?: 0,
            allowsAnyStart = true,
        )
        val straight = listOf(Point(REACH, 0), Point(0, REACH))
        val slanted = listOf(Point(REACH, REACH), Point(-REACH, REACH))
        fun through(p: Point, reach: Point) = Segment(p - reach, p + reach)
        val isFar = offset.length > pitch * FAR_PADS
        if (!isForVias) addInLine(first, second, if (inLineSlack == 0) DiffPair.PARALLEL_SLACK else inLineSlack, isFar, straight, slanted)
        for (i in 0..1) {
            for (j in 0..1) {
                val meetings = listOf(
                    crossingUnlessInLine(through(second, slanted[i]), through(first, slanted[j])),
                    if (i == j) null else through(first, straight[i]).lineCrossing(through(second, straight[j])),
                )
                for ((k, middle) in meetings.withIndex()) {
                    if (middle != null && middle != first && middle != second) {
                        addMeeting(first, second, middle, k == 0, isFar, isForVias)
                    }
                }
                if (isForVias) continue
                val slopes = listOf(
                    through(second, straight[i]).lineCrossing(through(first, slanted[j])),
                    through(first, straight[i]).lineCrossing(through(second, slanted[j])),
                )
                for (middle in slopes) if (middle != null && middle != first && middle != second) addSkewMeeting(first, second, middle)
            }
        }
        if (!buildsEntries) return
        for ((i, gate) in found.withIndex()) if (gate.positiveEntry == null) found[i] = gate.withEntriesFrom(first, second)
    }

    private fun crossingUnlessInLine(a: Segment, b: Segment): Point? = if (a.isInLineWith(b)) null else a.lineCrossing(b)

    /** Gates between and beside two places that are on one straight or diagonal line. */
    private fun addInLine(first: Point, second: Point, slack: Int, isFar: Boolean, straight: List<Point>, slanted: List<Point>) {
        for (i in 0..1) {
            fun areInLine(reach: Point) =
                Segment(first - reach, first + reach).isNearlyInLineWith(Segment(second - reach, second + reach), slack)
            val isSlanted = areInLine(slanted[i])
            if (!isSlanted && !areInLine(straight[i])) continue
            val half = gapVector(second - first, form.pitch + form.pitch / 2)
            val middle = (first + second) / 2
            found += PairGate(middle - half, middle + half, isSlanted, if (isFar) 2 else 1, ALL_DIRECTIONS)
            val way = gapVector(second - first, 2 * form.pitch)
            val across = way.perpendicular
            found += PairGate(first - way, first - way + across, isSlanted, 2, ALL_DIRECTIONS)
            found += PairGate(first - way, first - way - across, isSlanted, 2, ALL_DIRECTIONS)
            found += PairGate(second + way + across, second + way, isSlanted, 2, ALL_DIRECTIONS)
            found += PairGate(second + way - across, second + way, isSlanted, 2, ALL_DIRECTIONS)
        }
    }

    /** A gate where two lines meet at [middle] in a right angle. */
    private fun addMeeting(first: Point, second: Point, middle: Point, isDiagonal: Boolean, isFar: Boolean, isForVias: Boolean) {
        val side = ceil(form.pitch.toDouble() * sqrt(0.5)).toInt()
        val toFirst = (first - middle).resized(side)
        val back = Direction.of(first - second)?.turned(-2)
        val way = if (back != null && Direction.of(toFirst)?.cornerWith(back) == Corner.OBTUSE) back.opposite else back
        val gate = PairGate(
            middle + toFirst,
            middle + (second - middle).resized(side),
            isDiagonal,
            if (isFar) 10 else 20,
            way?.bit ?: 0,
            positiveWay = way,
            negativeWay = way,
        ).withEntriesFrom(first, second)
        add(gate)
        if (!isForVias) gate.extended(FAR)?.let { add(it, addsTurns = true) }
    }

    /** Gates where a straight and a diagonal line meet at [middle]. */
    private fun addSkewMeeting(first: Point, second: Point, middle: Point) {
        val pitch = form.pitch
        val long = ceil(pitch.toDouble() * sqrt(2.0)).toInt()
        for ((firstReach, secondReach) in listOf(long to pitch, pitch to long)) {
            val toFirst = (first - middle).resized(firstReach)
            val toSecond = (second - middle).resized(secondReach)
            val a = Direction.of(toFirst)
            val b = Direction.of(toSecond)
            if (a != null && b != null && a.cornerWith(b) == Corner.ACUTE) continue
            found += PairGate(middle + toFirst, middle + toSecond, isDiagonal = true)
        }
    }

    private fun PairGate.withEntriesFrom(first: Point, second: Point): PairGate = copy(
        positiveEntry = cornerTrace(positive, first, isDiagonal).reversed(),
        negativeEntry = cornerTrace(negative, second, isDiagonal).reversed(),
    )

    companion object {
        private const val WIDTHS_BEFORE_TURN = 3.0
        private const val IN_LINE_SHARE = 0.1
        private const val FAN_PRIORITY = 101
        private const val CONTINUATION_PRIORITY = 100
        private const val FAR = 400_000
        private const val REACH = 100
        private const val FAR_PADS = 3
        const val ALL_DIRECTIONS: Int = 0xffff

        /** All ways from a gate of [entries] to one of [targets] that a pair can take. */
        fun fits(entries: PairGates, targets: PairGates, fitsVias: Boolean, form: PairForm): List<PairFit> {
            val fits = ArrayList<PairFit>()
            for (startsDiagonal in listOf(true, false)) {
                for (entry in entries.gates) {
                    for (target in targets.gates) fitBetween(entry, target, startsDiagonal, fitsVias, form)?.let { fits += it }
                }
            }
            return fits
        }

        private fun isAligned(a: Point, b: Point): Boolean {
            val x = abs(a.x - b.x)
            val y = abs(a.y - b.y)
            return (x == 0 && y != 0) || x == y || (y == 0 && x != 0)
        }

        /** Half of a vector of at least [length] along [way]. */
        private fun gapVector(way: Point, length: Int): Point {
            if (way.length == 0) return way
            var half = length / 2
            while (true) {
                val vector = way.resized(half++)
                if ((vector * 2).length >= length) return vector
            }
        }
    }
}

internal fun polylineOf(first: Point, second: Point? = null, third: Point? = null): Polyline = Polyline().also {
    it.add(first)
    if (second != null) it.add(second)
    if (third != null) it.add(third)
}

/** The way from [entry] to [target], or null where the tracks would touch, turn too sharply or part. */
private fun fitBetween(entry: PairGate, target: PairGate, startsDiagonal: Boolean, fitsVias: Boolean, form: PairForm): PairFit? {
    val first = cornerTrace(entry.positive, target.positive, startsDiagonal)
    val second = cornerTrace(entry.negative, target.negative, startsDiagonal)
    if (first.segmentCount > 0) {
        val out = Direction.of(first.segment(0))
        val into = Direction.of(first.segment(first.segmentCount - 1))?.opposite
        if (entry.directions != 0 && (out == null || entry.directions and out.bit == 0)) return null
        if (target.directions != 0 && (into == null || target.directions and into.bit == 0)) return null
    }
    val positive = Polyline()
    val negative = Polyline()
    for ((whole, lead, own) in listOf(Triple(positive, entry.positiveEntry, first), Triple(negative, entry.negativeEntry, second))) {
        if (lead != null) {
            if (!turnsWell(lead, own, entry.allowsAnyStart)) return null
            whole.add(lead)
        }
        whole.add(own)
    }
    for ((whole, lead) in listOf(positive to target.positiveEntry, negative to target.negativeEntry)) {
        val back = lead?.reversed() ?: continue
        if (!turnsWell(whole, back, target.allowsAnyStart)) return null
        whole.add(back)
    }
    val firstWhole = positive.simplifyOnce()
    val secondWhole = negative.simplifyOnce()
    val coupled = coupledLength(firstWhole, secondWhole, form) ?: return null
    if (first.selfCrossing() != null || second.selfCrossing() != null || firstWhole.crosses(secondWhole)) return null
    if (fitsVias) {
        val least = form.viaDiameter / 2 + 1 + form.leastClearance - form.width / 2
        if (secondWhole.distanceTo(firstWhole.last()) < least || firstWhole.distanceTo(secondWhole.last()) < least) return null
    }
    val shorter = minOf(firstWhole.length, secondWhole.length).toFloat()
    val share = if (shorter >= 1f) coupled.toFloat() / shorter else 0f
    return PairFit(entry, target, startsDiagonal, firstWhole, secondWhole, share)
}

/** Whether a track that goes along [before] and then [after] turns by an eighth at most between them. */
private fun turnsWell(before: Polyline, after: Polyline, allowsAnyStart: Boolean): Boolean {
    if (before.segmentCount == 0 || after.segmentCount == 0) return true
    val first = Direction.of(before.segment(before.segmentCount - 1))
    val second = Direction.of(after.segment(0))
    if (first == null || second == null) return allowsAnyStart
    return first.cornerWith(second).let { it == Corner.STRAIGHT || it == Corner.OBTUSE }
}
