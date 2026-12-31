package dittotrace.board.view

import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.TrackSegment
import dittotrace.geometry.Box
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PickingTest {
    private val pads = "(pad \"1\" smd rect (at -2 0) (size 1 1) (layers \"F.Cu\" \"F.Mask\"))" +
        "(pad \"2\" thru_hole circle (at 2 0) (size 2 2) (drill 1) (layers \"*.Cu\"))"
    private val view = view(
        "(segment (start 0 10) (end 10 10) (width 1) (layer \"F.Cu\"))" +
            "(via (at 20 10) (size 2) (drill 1) (layers \"F.Cu\" \"B.Cu\"))" +
            footprint("U1", "10k", pads, at = "50 50") +
            "(zone (net 0) (layer \"B.Cu\") (hatch edge 0.5) (polygon (pts (xy 0 20) (xy 30 20) (xy 30 40) (xy 0 40))))" +
            line("Edge.Cuts", 0.0, 60.0, 10.0, 60.0, 0.2),
    )

    private fun at(x: Double, y: Double, accuracy: Double = 0.0, layers: LayerSet = LayerSet.ALL) =
        view.at(point(x, y), (accuracy * MM).toInt(), layers).map { it.key }

    private fun point(x: Double, y: Double) = Point((x * MM).toInt(), (y * MM).toInt())

    @Test
    fun whatIsAtAPoint() {
        assertEquals(listOf(ItemKey(0)), at(5.0, 10.4))
        assertEquals(emptyList(), at(5.0, 10.6))
        assertEquals(listOf(ItemKey(0)), at(5.0, 10.6, accuracy = 0.2))
        assertEquals(listOf(ItemKey(1)), at(20.9, 10.0))
        assertEquals(emptyList(), at(20.9, 10.0, layers = LayerSet.of(Layer.FRONT_SILK)))
        assertEquals(listOf(ItemKey(4)), at(5.0, 60.1))
    }

    @Test
    fun aZoneIsPickedByItsOutline() {
        assertEquals(listOf(ItemKey(3)), at(15.0, 20.05))
        assertEquals(listOf(ItemKey(3)), at(0.0, 19.85))
        assertEquals(emptyList(), at(15.0, 30.0))
    }

    @Test
    fun theSmallestComesFirst() {
        assertEquals(listOf(ItemKey(2, ItemKey.Part.PAD, 0), ItemKey(2)), at(48.0, 50.4))
        assertEquals(listOf(ItemKey(2)), at(49.0, 50.9))
    }

    @Test
    fun whatIsInAnArea() {
        fun keys(whole: Boolean, box: Box) = view.inside(box, whole).map { it.key }.sorted()
        val track = Box(-MM, 9 * MM, 5 * MM, 11 * MM)
        assertEquals(listOf(ItemKey(0)), keys(whole = false, track))
        assertEquals(emptyList(), keys(whole = true, track))
        assertEquals(listOf(ItemKey(0)), keys(whole = true, Box(-MM, 9 * MM, 11 * MM, 11 * MM)))
        assertEquals(emptyList(), keys(whole = false, Box(10 * MM, 25 * MM, 20 * MM, 35 * MM)))
        assertEquals(listOf(ItemKey(3)), keys(whole = false, Box(10 * MM, 15 * MM, 20 * MM, 35 * MM)))
    }

    @Test
    fun aLinePicksWhatItCrossesOrHolds() {
        fun lasso(points: List<Point>) = Polyline(points, closed = true)
        val around = lasso(listOf(point(-1.0, 8.0), point(12.0, 8.0), point(12.0, 12.0), point(-1.0, 12.0)))
        val half = lasso(listOf(point(-1.0, 8.0), point(5.0, 8.0), point(5.0, 12.0), point(-1.0, 12.0)))
        val track = view[ItemKey(0)]!!
        assertTrue(track.isPickedBy(around, whole = true))
        assertTrue(track.isPickedBy(half, whole = false))
        assertFalse(track.isPickedBy(half, whole = true))
        assertFalse(view[ItemKey(1)]!!.isPickedBy(around, whole = false))
        val zone = view[ItemKey(3)]!!
        assertTrue(zone.isPickedBy(Polyline(listOf(point(15.0, 15.0), point(15.0, 30.0))), whole = false))
        assertFalse(zone.isPickedBy(Polyline(listOf(point(15.0, 25.0), point(15.0, 30.0))), whole = false))
        val footprint = view[ItemKey(2)]!!
        val square = lasso(listOf(point(40.0, 40.0), point(60.0, 40.0), point(60.0, 60.0), point(40.0, 60.0)))
        assertTrue(footprint.isPickedBy(square, whole = true))
    }

    @Test
    fun anEditMovesOnlyWhatItTouches() {
        val track = view.board.items[0] as TrackSegment
        val board = view.board.edited {
            put(0, track.copy(start = point(0.0, 70.0), end = point(10.0, 70.0)))
            remove(1)
        }
        val after = view.of(board)
        assertEquals(emptyList(), after.at(point(5.0, 10.0)))
        assertEquals(emptyList(), after.at(point(20.0, 10.0)))
        assertEquals(listOf(ItemKey(0)), after.at(point(5.0, 70.0)).map { it.key })
        assertEquals(listOf(ItemKey(0)), view.at(point(5.0, 10.0)).map { it.key })
    }

    @Test
    fun hiddenFieldsAreNotFound() {
        val footprint = view.board.items[2] as Footprint
        fun texts(view: BoardView) = view.inside(Box(40 * MM, 40 * MM, 60 * MM, 60 * MM), whole = false).count {
            it.key.part ==
                ItemKey.Part.FIELD
        }
        assertEquals(2, texts(view))
        val hidden = footprint.copy(fields = footprint.fields.map { it.copy(isVisible = false) })
        assertEquals(0, texts(view.of(view.board.edited { put(2, hidden) })))
    }

    @Test
    fun endingsOfLinesArePicked() {
        fun ended(length: Double, width: Double, style: String) = view(
            "(gr_line (start 0 0) (end $length 0) (stroke (width $width) (type solid)) $style (layer \"F.Cu\"))",
        )[ItemKey(0)]!!
        val square = ended(1.0, 0.1, "(start_shape square (length 0.4) (width 0.4))")
        assertTrue(square.covers(point(0.0, 0.15)))
        assertTrue(square.isIn(Box(-50_000, 100_000, 50_000, 180_000), whole = false))
        val area = PolygonSet().also { square.addTo(it, Layer.FRONT_COPPER, 0, FINE_ERROR, ErrorSide.INSIDE) }
        assertEquals(-200_000, area.box.top)
        assertTrue(ended(0.1, 0.1, "(end_shape arrow (length 0.4) (width 0.4))").covers(point(-0.2, 0.1)))
    }

    @Test
    fun aClickPicksTheLayerThatIsWorkedOnFirst() {
        fun track(layer: String, y: Double, width: Double) = "(segment (start 0 $y) (end 10 $y) (width $width) (layer \"$layer\"))"
        val view = view(
            track("B.Cu", 0.0, 1.0) + track("F.Cu", 0.0, 2.0) + track("F.Cu", 1.5, 0.2) + line("F.SilkS", 0.0, 0.0, 10.0, 0.0, 3.0) +
                footprint("U1", "10k", "(pad \"1\" smd rect (at 0 0) (size 6 6) (layers \"F.Cu\"))", at = "5 0"),
        )
        fun picked(front: Layer, filter: PickFilter = PickFilter(), isFromBack: Boolean = false) =
            view.pick(point(5.0, 0.0), 0, front, filter, isFromBack).map { it.key }.filter { it.part != ItemKey.Part.FIELD }
        val pad = ItemKey(4, ItemKey.Part.PAD, 0)
        assertEquals(listOf(ItemKey(1), pad, ItemKey(4), ItemKey(3), ItemKey(0)), picked(Layer.FRONT_COPPER))
        assertEquals(ItemKey(0), picked(Layer.BACK_COPPER).first())
        assertEquals(ItemKey(3), picked(Layer.UNDEFINED).first())
        assertEquals(ItemKey(0), picked(Layer.UNDEFINED, isFromBack = true).first())
        val tracks = PickFilter(setOf(Pickable.TRACKS))
        assertEquals(listOf(ItemKey(1), ItemKey(0)), picked(Layer.FRONT_COPPER, tracks))
        assertEquals(listOf(ItemKey(0)), picked(Layer.FRONT_COPPER, tracks.copy(layers = LayerSet.of(Layer.BACK_COPPER))))
        assertEquals(emptyList(), picked(Layer.FRONT_COPPER, tracks.with(Pickable.TRACKS, isPicked = false)))
        // What is right under the pointer goes before what is near it.
        assertEquals(ItemKey(2), view.pick(point(9.0, 1.45), MM, Layer.FRONT_COPPER, tracks).first().key)
        assertEquals(ItemKey(1), view.pick(point(9.0, 1.45), MM, Layer.FRONT_COPPER, tracks)[1].key)
        assertEquals(4, view.pick(Box(0, -MM, 10 * MM, 2 * MM), whole = false, PickFilter(setOf(Pickable.TRACKS, Pickable.DRAWINGS))).size)
    }

    @Test
    fun lockedThingsCanBeLeftAlone() {
        val view = view("(segment (start 0 0) (end 10 0) (width 1) (locked yes) (layer \"F.Cu\"))")
        assertEquals(1, view.pick(Point.ZERO, 0, Layer.FRONT_COPPER).size)
        assertEquals(0, view.pick(Point.ZERO, 0, Layer.FRONT_COPPER, PickFilter(picksLocked = false)).size)
    }

    @Test
    fun manyThatMoveAreFoundWhereTheyAre() {
        val rows = 40
        val before = view(
            (0 until rows).joinToString("") { "(segment (start 0 $it) (end 10 $it) (width 0.2) (layer \"F.Cu\"))" },
        )
        assertEquals(listOf(ItemKey(3)), before.at(point(5.0, 3.0), 0).map { it.key })
        for (moved in listOf(1, rows)) {
            val after = before.of(
                before.board.edited {
                    for (i in 0 until moved) {
                        val track = find(i) as TrackSegment
                        put(i, track.copy(start = point(20.0, i.toDouble()), end = point(30.0, i.toDouble())))
                    }
                },
            )
            for (i in 0 until rows) {
                val there = listOf(5.0, 25.0).map { x -> after.at(point(x, i.toDouble()), 0).map { it.key } }
                assertEquals(if (i < moved) listOf(emptyList(), listOf(ItemKey(i))) else listOf(listOf(ItemKey(i)), emptyList()), there)
            }
        }
    }
}
