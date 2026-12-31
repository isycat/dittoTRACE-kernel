package dittotrace.geometry

import kotlin.math.abs

/**
 * Whether a loop past a place where rounding crossed the two sides of a narrow neck is a real region. It is one where,
 * at a point inside the loop and the rest of the ring, the input's answer is the one the loop claims, and no point of
 * the loop farther than [NEAR] from the input can differ from that one. The answer changes only across edges, so each
 * edge that enters the loop may cut off only a piece near one edge of the input. No other ring may enter the loop.
 */
internal fun ClipRings.isTwistReal(twist: Ring, waiting: Waiting? = null): Boolean {
    val rest = if (twist.isTwist) twist.owner else null
    val corners = arrayOf(point(twist.points), point(next[twist.points]), point(next[next[twist.points]]))
    if (isVerySmallTriangle(twist.points) && !hasRoom(corners)) return false
    val loop = TwistLoop(corners)
    val windings = Windings()
    val isClear = windInput(loop, windings) && windRings(loop, twist, rest, windings, waiting)
    return isClear && waiting?.ring == null && isClaimRight(loop.winding, rest, windings)
}

/** Adds up the paths of the input, or returns false where one tells that the loop is not real. */
private fun ClipRings.windInput(loop: TwistLoop, windings: Windings): Boolean {
    for (m in input.minima.indices) {
        val winding = windingOf(input.minima[m], loop, windings.near)
        if (winding == ON_EDGE) return false
        windings.input[if (input.minimaAreClip[m]) 1 else 0] += winding
    }
    return true
}

/** Adds up the other rings, or returns false where one tells that the loop is not real. */
private fun ClipRings.windRings(loop: TwistLoop, twist: Ring, rest: Ring?, windings: Windings, waiting: Waiting?): Boolean {
    for (ring in rings) {
        if (ring === twist || !isProper(ring.points) || isVerySmallTriangle(ring.points)) continue
        val winding = windingOf(ring, loop, isRest = ring === rest, windings.near)
        val isInTheWay = winding != 0 && ring !== rest && ring.isPending
        if (winding == ON_EDGE || (isInTheWay && waiting == null)) return false
        when {
            ring === rest -> windings.rest += winding
            !ring.isPending -> windings.other += winding
            isInTheWay -> waiting?.ring = ring
        }
    }
    return true
}

/** How the path from [minimum] to the next one winds about the point inside the loop, or [ON_EDGE] where it goes through that point or enters the loop. */
private fun ClipRings.windingOf(minimum: Int, loop: TwistLoop, near: MutableList<Segment>): Int {
    var winding = 0
    var v = minimum
    do {
        val a = Point(input.at[v])
        val b = Point(input.at[input.next[v]])
        if (!(loop.isDeep(a) && loop.isDeep(b))) {
            val turn = loop.windingOf(a, b)
            if (turn == ON_EDGE || (loop.isEnteredBy(a, b) && !loop.cutsOffNear(a, b, a, b))) return ON_EDGE
            winding += turn
            if (loop.isNearBox(a, b)) near.add(Segment(a, b))
        }
        v = input.next[v]
    } while (!input.isLowest(v))
    return winding
}

/** How [ring] winds about the point inside the loop, or [ON_EDGE] where it goes through that point or enters the loop. */
private fun ClipRings.windingOf(ring: Ring, loop: TwistLoop, isRest: Boolean, near: List<Segment>): Int {
    var winding = 0
    forEachPoint(ring.points) {
        val a = point(it)
        val b = point(next[it])
        val isPassed = !isRest && !isTree && loop.isDeep(a) && loop.isDeep(b)
        val turn = if (isPassed) 0 else loop.windingOf(a, b)
        val isEntered = !isPassed && loop.isEnteredBy(a, b) && (!isRest || near.none { s -> loop.cutsOffNear(a, b, s.a, s.b) })
        if (turn == ON_EDGE || isEntered) return ON_EDGE
        winding += turn
    }
    return winding
}

private fun ClipRings.isClaimRight(loopWinding: Int, rest: Ring?, windings: Windings): Boolean {
    val around = if (rest == null) -loopWinding else windings.rest
    // Alone, a small triangle is an island where nothing else is filled, or a hole in one outer ring.
    val isAlone = if (rest == null) around < 0 else around > 0
    if (loopWinding == 0 || around != -loopWinding || windings.other != (if (isAlone) 0 else 1)) return false
    if (rest != null && isTree && rest.node?.isHole != (around < 0)) return false
    val inSubject = isFilled(windings.input[0])
    val inClip = isFilled(windings.input[1])
    val isInside = when (type) {
        ClipType.INTERSECTION -> inSubject && inClip
        ClipType.UNION -> inSubject || inClip
        ClipType.DIFFERENCE -> inSubject && !inClip
        ClipType.XOR -> inSubject != inClip
    }
    return isInside == (around < 0)
}

private fun ClipRings.isFilled(winding: Int) = when (fill) {
    FillRule.EVEN_ODD -> winding and 1 != 0
    FillRule.NON_ZERO -> winding != 0
    FillRule.POSITIVE -> winding > 0
}

/** Whether a small triangle has room for a point [NEAR] from each side. */
private fun ClipRings.hasRoom(corners: Array<Point>): Boolean {
    val k = when {
        areReallyClose(corners[0], corners[1]) -> 0
        areReallyClose(corners[1], corners[2]) -> 1
        else -> 2
    }
    val a = corners[k]
    val b = corners[(k + 1) % TRIANGLE_CORNERS]
    val c = corners[(k + 2) % TRIANGLE_CORNERS]
    val area = (b.x.toLong() - a.x) * (c.y.toLong() - a.y) - (b.y.toLong() - a.y) * (c.x.toLong() - a.x)
    val around = a.toReal().distanceTo(b.toReal()) + b.toReal().distanceTo(c.toReal()) + c.toReal().distanceTo(a.toReal())
    return abs(area).toDouble() >= NEAR * around
}
