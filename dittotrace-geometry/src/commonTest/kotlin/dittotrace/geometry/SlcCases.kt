package dittotrace.geometry

/** Lines with arcs that meet, that lie apart and that are repeated. Each instance has lines of its own to change. */
internal class SlcCases {
    private val arcCircle = Arc(Point(183450000, 128360000), Point(183850000, 128360000), Point(183450000, 128360000))
    private val arc0a = Arc(Point(183450000, 128360000), Point(183650000, 128560000), Point(183850000, 128360000))
    private val arc0b = Arc(Point(183850000, 128360000), Point(183650000, 128160000), Point(183450000, 128360000))
    private val arc1 = Arc(Point(183850000, 128360000), Point(183638550, 128640305), Point(183500000, 129204974))
    private val arc2 = Arc(Point(283450000, 228360000), Point(283650000, 228560000), Point(283850000, 228360000))
    private val arc3 = Arc(Point(0, 0), Point(24142136, 10000000), Point(0, 20000000))

    val circle1Arc = lineOfArcs(arcCircle).also { it.isClosed = true }
    val circle2Arcs = lineOfArcs(arc0a, arc0b).also { it.isClosed = true }
    val arcsCoincident = lineOfArcs(arc0a, arc1)
    val arcsCoincidentClosed = lineOfArcs(arc0a, arc1).also { it.isClosed = true }
    val arcsIndependent = lineOfArcs(arc0a, arc2)
    val duplicateArcs = lineOfArcs(arc0a, arc1, arc1)
    val arcAndPoint = lineOfArcs(arc0a).also { it.add(Point(233450000, 228360000)) }
    val arcsAndSegMixed = arcAndPoint.copy().also { it.add(arc2, Arc.FINE_ERROR) }
    val emptyChain = Polyline()
    val onePoint = polyline(listOf(Point(233450000, 228360000)))
    val twoPoints = polyline(listOf(Point(233450000, 228360000), Point(263450000, 258360000)))
    val threePoints = twoPoints.copy().also { it.add(Point(263450000, 308360000)) }
    val segAndArcCoincident = polyline(listOf(Point(0, 20000000))).also { it.add(arc3, Arc.FINE_ERROR) }

    private fun lineOfArcs(vararg arcs: Arc) = Polyline().also { line -> arcs.forEach { line.add(it, Arc.FINE_ERROR) } }
}
