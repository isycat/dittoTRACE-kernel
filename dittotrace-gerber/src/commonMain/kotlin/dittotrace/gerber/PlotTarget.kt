package dittotrace.gerber

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment

/** Where an arc is: about [center] from [start] on by [sweep]. Angles grow from x towards y, which points down. */
data class ArcPlace(val center: Point, val radius: Double, val start: Angle, val sweep: Angle)

/** What a layer of a board can be drawn on: a Gerber file, or something that shows the same shapes. */
interface PlotTarget {
    /** Says that what follows is drawn, or with false that it takes away from what is there. */
    fun polarity(isDark: Boolean)

    /** Puts down [shape] with its middle at [at]. */
    fun flash(shape: FlashedShape, at: Point, item: ItemAttributes = ItemAttributes.NONE)

    /** Straight lines that are one item, as those of a text. */
    fun strokes(segments: List<Segment>, width: Int, item: ItemAttributes = ItemAttributes.NONE)

    fun arc(place: ArcPlace, width: Int, item: ItemAttributes = ItemAttributes.NONE)

    fun circle(center: Point, diameter: Int, width: Int, item: ItemAttributes = ItemAttributes.NONE)

    /** A filled circle. */
    fun disc(center: Point, diameter: Int, item: ItemAttributes = ItemAttributes.NONE)

    /** The [line] itself, and not what is in it. */
    fun outline(line: Polyline, width: Int, item: ItemAttributes = ItemAttributes.NONE)

    /** What is within [line], which may not cross itself or have holes. */
    fun region(line: Polyline, item: ItemAttributes = ItemAttributes.NONE)

    /** Ends what belongs together, so that nothing said of it goes on for what follows. */
    fun endGroup()
}

/** A straight line with round ends. One of no length is a dot. */
fun PlotTarget.segment(segment: Segment, width: Int, item: ItemAttributes = ItemAttributes.NONE) = strokes(listOf(segment), width, item)
