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
        curved(null, arc(-4300000, -6950000, 2000000, 0, -4300000, 6950000), arc(-4300000, 2200000, -2700000, 0, -4300000, -2200000)),
    )

    val curvedWithHoles: PolygonSet
        get() {
            val outline = curved(
                Point(244000, 180000),
                arc(582000, 232000, 614000, 354000, 450000, 436000),
                arc(450000, 436000, 310000, 480000, 502000, 614000),
                last = Point(872000, 202000),
            )
            val hole = curved(
                Point(370000, 482000),
                arc(342000, 576000, 436000, 552000, 474000, 622000),
                arc(474000, 622000, 534000, 520000, 518000, 470000),
            )
            return PolygonSet(mutableListOf(Polygon(mutableListOf(outline, hole, eye(0)))))
        }

    val manyCurvedWithHoles: PolygonSet
        get() {
            val outline = curved(
                Point(640000, 840000),
                arc(829000, 959000, 990000, 736000, 951000, 461000),
                arc(951000, 461000, 600000, 572000, 620000, 726000),
            )
            val hole = curved(
                Point(670000, 482000),
                arc(642000, 576000, 736000, 652000, 774000, 622000),
                arc(774000, 622000, 834000, 520000, 818000, 470000),
            )
            return curvedWithHoles.also { it.polygons += Polygon(mutableListOf(outline, hole, eye(0))) }
        }

    /** Overlaps the other two. */
    val overlapping: PolygonSet
        get() {
            val outline = curved(
                Point(340000, 540000),
                arc(629000, 659000, 790000, 436000, 751000, 161000),
                arc(651000, 161000, 300000, 272000, 320000, 426000),
            )
            return PolygonSet(mutableListOf(Polygon(mutableListOf(outline, eye(200000)))))
        }

    private fun eye(down: Int) = curved(
        null,
        arc(680000, 286000 + down, 728000, 306000 + down, 760000, 258000 + down),
        arc(760000, 258000 + down, 746000, 222000 + down, 686000, 260000 + down),
    )

    private fun arc(startX: Int, startY: Int, midX: Int, midY: Int, endX: Int, endY: Int) =
        Arc(Point(startX, startY), Point(midX, midY), Point(endX, endY))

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
