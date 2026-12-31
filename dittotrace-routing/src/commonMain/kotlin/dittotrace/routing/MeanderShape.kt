package dittotrace.routing

import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.first
import dittotrace.geometry.last
import dittotrace.geometry.lineProjection
import dittotrace.geometry.mirrored
import dittotrace.geometry.resized
import dittotrace.geometry.toReal
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** What the turns of a track ask of what is tuned. */
internal interface MeanderHost {
    var settings: MeanderSettings
    val clearance: Int

    /** Whether there is room for [shape]. */
    fun fits(shape: MeanderShape): Boolean
}

/** A part of a tuned track, or of both tracks of a pair where [isDual]: a turn, or a corner of the track as it was. */
internal class MeanderShape(private val host: MeanderHost, val width: Int, private val isDual: Boolean, private val offset: Int) {
    enum class Kind {
        /** A turn by itself. */
        SINGLE,
        START,
        TURN,
        FINISH,
        CORNER,

        /** A turn that is left out. */
        EMPTY,
    }

    var kind = Kind.SINGLE
    var amplitude = 0
        private set

    /** The length along the track that the turn has to take up, or 0 where it is what comes of its form. */
    var fixedBase = 0
    private var isMirrored = false
    private var from = Point.ZERO
    private var along = Segment(Point.ZERO, Point.ZERO)

    /** The part of the track that this is in place of. */
    var base = along
        private set
    val paths = arrayOf(Polyline(), Polyline())
    private var meanRadius = 0

    val isTurn: Boolean get() = kind != Kind.CORNER && kind != Kind.EMPTY
    val baseLength: Int get() = base.length
    val length: Long get() = paths[0].length

    /** How much longer the track gets by this. */
    val gain: Long get() = length - baseLength

    fun copy(): MeanderShape = MeanderShape(host, width, isDual, offset).also { it.take(this) }

    private fun take(other: MeanderShape) {
        kind = other.kind
        amplitude = other.amplitude
        fixedBase = other.fixedBase
        isMirrored = other.isMirrored
        from = other.from
        along = other.along
        base = other.base
        meanRadius = other.meanRadius
        other.paths.copyInto(paths)
    }

    /** Makes this a corner, or an arc, of the track as it was: [first], and [second] in the other track. */
    fun keep(first: Polyline, second: Polyline) {
        kind = Kind.CORNER
        paths[0] = first
        paths[1] = second
        base = Segment(first.last(), first.last())
    }

    val leastAmplitude: Int get() {
        val own = if (host.settings.isRounded) width else (width * CHAMFER_SHARE).toInt()
        return max(host.settings.leastAmplitude, abs(offset) + own)
    }

    private val leastRadius: Int get() = if (host.settings.isRounded) {
        abs(offset) + width / 2
    } else {
        (abs(offset) + width / 2 * (1 - EIGHTH_TAN)).toInt()
    }

    val cornerRadius: Int get() {
        if (amplitude == 0) return 0
        val most = min((amplitude + abs(offset)) / 2, spacing / 2)
        val least = leastRadius
        if (most < least) return most
        return (spacing.toLong() * host.settings.cornerPercent / 200).toInt().coerceIn(least, most)
    }

    val spacing: Int get() = max(width + host.clearance + if (isDual) 2 * abs(offset) else 0, host.settings.spacing)

    /** The largest turn of [kind] with room on the track [along] from [from] on. Whether there is one. */
    fun fit(kind: Kind, along: Segment, from: Point, isMirrored: Boolean): Boolean {
        this.kind = kind
        this.along = along
        this.from = from
        this.isMirrored = isMirrored
        val least = leastAmplitude
        for (tried in max(host.settings.mostAmplitude, least) downTo least step host.settings.step) {
            amplitude = tried
            rebuild()
            if (meanRadius >= width / 2 && host.fits(this)) return true
        }
        return false
    }

    /** [fit], but only if after it there is also room for a turn of [next] on the other side. */
    fun fitBefore(next: Kind, kind: Kind, along: Segment, from: Point, isMirrored: Boolean): Boolean {
        val own = MeanderShape(host, width, isDual, offset)
        val other = MeanderShape(host, width, isDual, offset)
        if (!own.fit(kind, along, from, isMirrored) || !other.fit(next, along, own.base.b, !isMirrored)) return false
        take(own)
        return true
    }

    fun rebuild() {
        paths[0] = path(along.b - along.a, if (isDual) offset else 0)
        if (isDual) paths[1] = path(along.b - along.a, -offset)
        findBase()
    }

    fun resize(amplitude: Int) {
        this.amplitude = max(amplitude, leastAmplitude)
        rebuild()
    }

    fun empty() {
        findBase()
        kind = Kind.EMPTY
        amplitude = 0
        paths[0] = path(base.b - base.a, if (isDual) offset else 0)
        if (isDual) paths[1] = path(base.b - base.a, -offset)
    }

    /** What the turn gains at least, when it takes up as much of the track as now. */
    fun leastGain(): Long {
        val least = copy()
        least.fixedBase = baseLength
        least.resize(leastAmplitude)
        return least.length - baseLength
    }

    private fun findBase() {
        val first = paths[0]
        val second = paths[1]
        base = if (isDual) {
            Segment(
                along.lineProjection((first.first() + second.first()) / 2),
                along.lineProjection((first.last() + second.last()) / 2),
            )
        } else {
            Segment(along.lineProjection(first.first()), along.lineProjection(first.last()))
        }
    }

    private fun path(direction: Point, trackOffset: Int): Polyline {
        val offset = if (isMirrored) -trackOffset else trackOffset
        val gap = abs(offset)
        val spacing = spacing
        var radius = min(cornerRadius, min((amplitude + gap) / 2, spacing / 2))
        if (radius < offset) radius = offset
        meanRadius = radius
        val outer = radius - offset
        val inner = radius + offset
        val narrow = min(outer, inner)
        val side = amplitude - 2 * radius + gap
        val top = spacing - 2 * radius
        val way = direction.toReal()
        val along = way.resized(offset.toDouble())
        val start = from.toReal() + along.perpendicular
        val beside = from.toReal() - along

        /** The top of a turn, as wide as it takes to fill the fixed base, which has [rest] besides. */
        fun top(rest: Int) = if (fixedBase == 0) top else max(top, fixedBase - rest)
        val turtle = when (kind) {
            Kind.CORNER, Kind.EMPTY -> Turtle(start, way).also { it.end(start + way) }
            Kind.START -> Turtle(start, way).also {
                it.miter(outer, false)
                it.arch(side, inner, top(outer + inner * 2 - offset))
                it.forward(narrow)
                it.forward(gap)
            }
            Kind.FINISH -> Turtle(beside, way.perpendicular).also {
                it.forward(narrow)
                it.forward(gap)
                it.arch(side, inner, top(radius + spacing))
                it.miter(outer, false)
                it.end(start + way.resized((if (fixedBase >= spacing + radius) fixedBase else 2 * spacing - radius).toDouble()))
            }
            Kind.TURN -> Turtle(beside, way.perpendicular).also {
                it.forward(gap)
                it.arch(amplitude - radius, inner, top(inner * 2 - offset * 2))
                it.forward(gap)
            }
            Kind.SINGLE -> Turtle(start, way).also {
                it.miter(outer, false)
                it.arch(side, inner, if (fixedBase == 0) top else max(top, (fixedBase - outer * 2 - inner * 2) / 2))
                it.miter(outer, false)
                it.end(start + way.resized(2.0 * spacing))
            }
        }
        return if (isMirrored) turtle.path.mirrored(Segment(from, from + direction)) else turtle.path
    }

    /** Draws a path from [at] in the direction [way]. */
    private inner class Turtle(private var at: RealPoint, private var way: RealPoint) {
        val path = Polyline()

        init {
            path.add(at.cut())
        }

        fun end(place: RealPoint) = path.add(place.cut())

        fun forward(length: Int) {
            if (length < LEAST_SIDE) return
            at += way.resized(length.toDouble())
            path.add(at.cut())
        }

        fun arch(side: Int, corner: Int, top: Int) {
            forward(side)
            miter(corner, true)
            forward(top)
            miter(corner, true)
            forward(side)
        }

        fun miter(radius: Int, turnsBack: Boolean) {
            if (radius > 0) {
                corner(way.resized(radius.toDouble()), turnsBack)
                at = path.last().toReal()
            }
            way = if (turnsBack) way.turnedBack() else way.perpendicular
        }

        private fun corner(ahead: RealPoint, turnsBack: Boolean) {
            val sign = if (turnsBack) -1.0 else 1.0
            val aside = ahead.perpendicular
            val end = at + ahead + aside * sign
            path.add(at.cut())
            if (host.settings.isRounded) {
                path.add(Arc.ofSweep(at.cut(), end.cut(), Angle(sign * QUARTER)))
                return
            }
            val isOuter = isDual && ahead.length > meanRadius
            val cut = if (isOuter) -2 * abs(offset) * EIGHTH_TAN else 0.0
            path.add((at - ahead.resized(cut)).cut())
            path.add((at + ahead + (aside + aside.resized(cut)) * sign).cut())
            path.add(end.cut())
        }
    }

    private companion object {
        /** Straight pieces shorter than this are left out. */
        const val LEAST_SIDE = 5
        const val QUARTER = 90.0

        /** The tangent of 22.5 degrees. */
        const val EIGHTH_TAN = 0.41421356237309503

        /** The least amplitude of a turn with cut corners, for its width. */
        const val CHAMFER_SHARE = 0.6634702554001327

        fun RealPoint.cut() = Point(x.toInt(), y.toInt())

        /** A quarter turn against [perpendicular]. */
        fun RealPoint.turnedBack() = RealPoint(y, -x)
    }
}
