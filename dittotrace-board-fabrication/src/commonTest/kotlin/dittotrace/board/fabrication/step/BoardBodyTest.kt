package dittotrace.board.fabrication.step

import dittotrace.board.fabrication.book
import dittotrace.board.fabrication.footprint
import dittotrace.board.fabrication.via
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.BoardOutline
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.addCircle
import dittotrace.model.Layer
import dittotrace.step.Rim
import dittotrace.step.Ring
import dittotrace.step.Slab
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BoardBodyTest {
    private val outline = "(gr_rect (start 0 0) (end 20 10) (stroke (width 0.1) (type default)) (fill no) (layer \"Edge.Cuts\"))"

    private fun pad(at: String, drill: String, kind: String = "thru_hole", more: String = "") =
        "(pad \"1\" $kind circle (at $at) (size 3 3) (drill $drill) (layers \"*.Cu\" \"*.Mask\") $more)"

    private fun bodies(book: RuleBook, isWhole: Boolean = false): Pair<List<Slab>, Drilling> {
        val board = book.facts.board
        val heights = BoardHeights(board, isWhole)
        val drilling = Drilling(Space(Point.ZERO), heights)
        return drilling.body(BoardOutline.of(board, keepsArcs = true).area, holes(book.facts.view, heights)) to drilling
    }

    private fun assertRings(expected: List<Ring>, found: List<Ring>) {
        assertEquals(expected.size, found.size, "$found")
        for ((a, b) in expected zip found) assertTrue(abs(a.z - b.z) < 1e-9 && abs(a.radius - b.radius) < 1e-9, "$found")
    }

    @Test
    fun aBodyHasBoresAndSlots() {
        val parts = footprint("J1", pad("0 0", "1") + pad("5 0", "oval 2 1") + pad("0 3", "1.2", "np_thru_hole"), at = "5 5")
        val body = bodies(book(outline + parts)).first.single()
        assertEquals(0.0, body.bottom)
        assertEquals(1.51, body.top, 1e-9)
        assertEquals(4, assertIs<Rim.Line>(body.rim).contour.corners.size)
        assertEquals(listOf(0.5, 0.6), body.bores.map { it.widest })
        assertEquals(-5.0, body.bores.first().center.y)
        assertEquals(listOf(false, true, false, true), body.holes.single().corners.map { it.about != null })
    }

    @Test
    fun aBodyThatStandsForAllIsAsThickAsTheBoard() {
        val parts = footprint("J1", pad("0 0", "1") + pad("5 0", "oval 2 1"), at = "5 5")
        val book = book(outline + parts + via(15, 5))
        val body = bodies(book, isWhole = true).first.single()
        assertEquals(1.6, body.top - body.bottom, 1e-9)
        assertEquals(book.facts.board.setup.thickness / 1e6, body.top - body.bottom, 1e-9)
        assertTrue(body.bores.isNotEmpty() && body.holes.isNotEmpty())
        for (bore in body.bores) assertEquals(listOf(body.top, body.bottom), listOf(bore.rings.first().z, bore.rings.last().z))
    }

    @Test
    fun holesThatTouchBecomeOneOutline() {
        val parts = footprint("J1", pad("0 0", "1") + pad("0.8 0", "1") + pad("-5 0", "1") + pad("5 0", "1"), at = "5 5")
        val body = bodies(book(outline + parts)).first.single()
        assertEquals(1, body.bores.size)
        // Two holes that run into each other are two arcs, and the one on the edge is an arc in the outline.
        assertEquals(2, body.holes.single().corners.count { it.about != null })
        assertEquals(1, assertIs<Rim.Line>(body.rim).contour.corners.count { it.about != null })
    }

    @Test
    fun holesOutsideTheBoardAreLeftOut() {
        val body = bodies(book(outline + footprint("J1", pad("0 0", "1"), at = "30 5"))).first.single()
        assertTrue(body.bores.isEmpty() && body.holes.isEmpty())
    }

    @Test
    fun holesAreWidenedFromBothSides() {
        val bore = "(front_post_machining counterbore (size 2) (depth 0.535))"
        val cone = "(back_post_machining countersink (size 2) (angle 90))"
        val book = book(outline + footprint("H1", pad("0 0", "1", more = bore + cone), at = "5 5"))
        val rings = bodies(book).first.single().bores.single().rings
        // Both measures count from the outside of the copper, which is 0.035 thick.
        assertRings(listOf(Ring(1.51, 1.0), Ring(1.01, 1.0), Ring(1.01, 0.5), Ring(0.465, 0.5), Ring(0.0, 0.965)), rings)
    }

    @Test
    fun aBlindHoleEndsWithinTheBody() {
        val blind = "(via blind (at 5 5) (size 0.6) (drill 0.3) (layers \"F.Cu\" \"In1.Cu\"))"
        val book = book(outline + blind + via(10, 5), copper = 4)
        val bores = bodies(book).first.single().bores
        assertEquals(listOf(false, true), bores.map { it.rings.last().z == 0.0 })
        val copper = BoardHeights(book.facts.board).copper(Layer.IN_1)
        assertEquals(copper.start, bores.first().rings.last().z)
    }

    @Test
    fun aWidenedSlotIsReported() {
        val bore = "(front_post_machining counterbore (size 3) (depth 0.5))"
        val (body, drilling) = bodies(book(outline + footprint("H1", pad("0 0", "oval 2 1", more = bore), at = "5 5")))
        assertEquals(1, body.single().holes.size)
        assertEquals("H1", drilling.simplified.single().reference)
    }

    @Test
    fun cornersOnACircleBecomeOneAgain() {
        val circle = PolygonSet().also { it.addCircle(Point(5_000_000, 5_000_000), 1_000_000, 5_000, ErrorSide.INSIDE) }
        val rim = assertIs<Rim.Circle>(Space(Point.ZERO).slab(circle.polygons.single(), 0.0, 1.0).rim)
        assertEquals(1.0, rim.radius, 1e-3)
        assertEquals(5.0, rim.center.x, 1e-3)
        val square = Polyline(listOf(Point(0, 0), Point(1_000_000, 0), Point(1_000_000, 1_000_000), Point(0, 1_000_000)), closed = true)
        assertTrue(square.withArcs().arcs.isEmpty())
    }
}
