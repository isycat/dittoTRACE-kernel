package dittotrace.board

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.resized
import dittotrace.geometry.rotated
import kotlin.math.abs
import kotlin.math.sign

/** The line from one arrow to the other, null for a kind that has not two. */
val Dimension.bar: Segment? get() = when (val kind = kind) {
    is Dimension.Aligned -> {
        val along = end - start
        val across = if (kind.height > 0) Point(-along.y, along.x) else Point(along.y, -along.x)
        across.resized(abs(kind.height)).let { Segment(start + it, end + it) }
    }
    is Dimension.Orthogonal -> {
        val from = start + if (kind.isVertical) Point(kind.height, 0) else Point(0, kind.height)
        Segment(from, if (kind.isVertical) Point(from.x, end.y) else Point(end.x, from.y))
    }
    else -> null
}

/** Where the line of a radius turns to its text, null for other kinds. */
val Dimension.knee: Point? get() = (kind as? Dimension.Radial)?.let { end + (end - start).resized(it.leaderLength) }

/** Where the text is, which beside or in the line between two arrows is not where [Dimension.text] says. */
val Dimension.textPlace: Point get() {
    val bar = bar ?: return if (kind == Dimension.Center) start else text.at
    val middle = (bar.b - bar.a) / 2
    val format = text.content.format
    return when (lines.textPlace) {
        Dimension.TextPlace.OUTSIDE -> bar.a + middle + above(middle).resized(format.penWidth() + format.size.y)
        Dimension.TextPlace.IN_LINE -> bar.a + middle
        Dimension.TextPlace.FREE -> text.at
    }
}

/** From a line that goes [along], the way to its upper side, or to the left of one that is upright. */
private fun above(along: Point): Point = along.rotated(
    when {
        along.x == 0 -> Angle.QUARTER * -along.y.sign.toDouble()
        along.x < 0 -> -Angle.QUARTER
        else -> Angle.QUARTER
    },
)
