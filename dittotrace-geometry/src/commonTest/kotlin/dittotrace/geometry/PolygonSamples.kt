package dittotrace.geometry

/** The polygon sets that KiCad's tests of polygon sets share. */
object PolygonSamples {
    val holeyPoints: List<Point> = listOf(
        Point(100, 100), Point(0, 100), Point(0, 0), Point(100, 0),
        Point(10, 10), Point(10, 20), Point(15, 15), Point(20, 20), Point(20, 10),
        Point(40, 10), Point(40, 20), Point(60, 10),
    )

    /** A square with a pentagon and a triangle cut out of it. */
    val holey: PolygonSet get() = polygonOf(holeyPoints.subList(0, 4), holeyPoints.subList(4, 9), holeyPoints.subList(9, 12))

    /** Its line comes round to an arc's first point when it is read back from the clipper. */
    val wrapping: PolygonSet get() = polygonsOf(
        curved(
            null,
            Arc(Point(-4300000, -6950000), Point(2000000, 0), Point(-4300000, 6950000)),
            Arc(Point(-4300000, 2200000), Point(-2700000, 0), Point(-4300000, -2200000)),
        ),
    )

    val curvedWithHoles: PolygonSet
        get() {
            val outline = curved(
                Point(244000, 180000),
                Arc(Point(582000, 232000), Point(614000, 354000), Point(450000, 436000)),
                Arc(Point(450000, 436000), Point(310000, 480000), Point(502000, 614000)),
                last = Point(872000, 202000),
            )
            val hole = curved(
                Point(370000, 482000),
                Arc(Point(342000, 576000), Point(436000, 552000), Point(474000, 622000)),
                Arc(Point(474000, 622000), Point(534000, 520000), Point(518000, 470000)),
            )
            return PolygonSet(mutableListOf(Polygon(mutableListOf(outline, hole, eye(0)))))
        }

    val manyCurvedWithHoles: PolygonSet
        get() {
            val outline = curved(
                Point(640000, 840000),
                Arc(Point(829000, 959000), Point(990000, 736000), Point(951000, 461000)),
                Arc(Point(951000, 461000), Point(600000, 572000), Point(620000, 726000)),
            )
            val hole = curved(
                Point(670000, 482000),
                Arc(Point(642000, 576000), Point(736000, 652000), Point(774000, 622000)),
                Arc(Point(774000, 622000), Point(834000, 520000), Point(818000, 470000)),
            )
            return curvedWithHoles.also { it.polygons += Polygon(mutableListOf(outline, hole, eye(0))) }
        }

    /** Overlaps the other two. */
    val overlapping: PolygonSet
        get() {
            val outline = curved(
                Point(340000, 540000),
                Arc(Point(629000, 659000), Point(790000, 436000), Point(751000, 161000)),
                Arc(Point(651000, 161000), Point(300000, 272000), Point(320000, 426000)),
            )
            return PolygonSet(mutableListOf(Polygon(mutableListOf(outline, eye(200000)))))
        }

    private fun eye(down: Int) = curved(
        null,
        Arc(Point(680000, 286000 + down), Point(728000, 306000 + down), Point(760000, 258000 + down)),
        Arc(Point(760000, 258000 + down), Point(746000, 222000 + down), Point(686000, 260000 + down)),
    )

    private fun curved(first: Point?, vararg arcs: Arc, last: Point? = null): Polyline {
        val line = Polyline()
        first?.let(line::add)
        arcs.forEach { line.add(it) }
        last?.let(line::add)
        line.isClosed = true
        return line
    }

    private fun polygonOf(vararg contours: List<Point>) =
        PolygonSet(mutableListOf(Polygon(contours.mapTo(mutableListOf()) { polyline(it, closed = true) })))
}
