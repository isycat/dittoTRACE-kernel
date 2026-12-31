package dittotrace.board

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.geometry.cos
import dittotrace.geometry.sin
import dittotrace.maths.cos
import dittotrace.maths.sin

/**
 * The sizes that [transform] gives to what is in a pad turned by [angle]. What is round grows evenly, and so stays round; the rest
 * grows along the axes of the pad.
 */
internal fun PadStack.scaled(transform: Transform, angle: Angle): PadStack {
    val c = angle.cos().let { it * it }
    val s = angle.sin().let { it * it }
    val own = Transform(
        scaleX = transform.scaleX * c + transform.scaleY * s,
        scaleY = transform.scaleX * s + transform.scaleY * c,
    )
    fun even(size: Point) = Point(transform.applyToLength(size.x), transform.applyToLength(size.y))
    fun Drill.scaled() = copy(size = if (isSlot) own.apply(size) else even(size))
    fun SideFinish.scaled() = copy(mouth = mouth?.let { it.copy(size = transform.applyToLength(it.size)) })
    return withShapes { shape ->
        shape.copy(
            size = if (shape.kind == PadShape.Kind.CIRCLE) even(shape.size) else own.apply(shape.size),
            offset = own.apply(shape.offset),
            delta = own.apply(shape.delta),
            primitives = shape.primitives.map { it.copy(figure = it.figure.placed(own), width = own.applyToLength(maxOf(0, it.width))) },
        )
    }.copy(
        drill = drill?.scaled(),
        secondDrill = secondDrill?.scaled(),
        thirdDrill = thirdDrill?.scaled(),
        front = front.scaled(),
        back = back.scaled(),
    )
}
