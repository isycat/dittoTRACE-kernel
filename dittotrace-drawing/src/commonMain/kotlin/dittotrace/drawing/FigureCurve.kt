package dittotrace.drawing

import dittotrace.geometry.Arc
import dittotrace.geometry.Circle
import dittotrace.geometry.Curve
import dittotrace.geometry.Segment

/** The line of the figure as one curve, without its pen and with square corners; null for what is made of several. */
fun Figure.curve(): Curve? = when (this) {
    is Figure.Segment -> Segment(start, end)
    is Figure.Arc -> Arc(start, mid, end, 0)
    is Figure.Circle -> Circle(center, radius)
    is Figure.Rectangle -> box
    is Figure.Ellipse -> curve()
    is Figure.Bezier, is Figure.Polygon -> null
}
