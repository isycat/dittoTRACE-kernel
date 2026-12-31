package dittotrace.board.snapping

import dittotrace.board.Board
import dittotrace.board.LocalGrid
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalGridsTest {
    private val square = LocalGrid(Uuid(1, 1), Point(1000, 1000), LocalGrid.Square(Point(100, 55), Point(10, 20)))
    private val round = LocalGrid(Uuid(1, 2), Point(1000, 1000), LocalGrid.Polar(100, Angle.HALF, 30, Angle(45.0)))

    @Test
    fun aSquareGridEndsWithItsArea() {
        assertEquals(Point(1010, 1020), square.nearest(Point(1012, 1015)))
        assertEquals(Point(1100, 960), square.nearest(Point(1300, 700)))
        assertTrue(square.covers(Point(1100, 1055)))
        assertFalse(square.covers(Point(1100, 1056)))
        val turned = square.copy(rotation = Angle.QUARTER)
        assertEquals(Point(1020, 990), turned.nearest(Point(1015, 988)))
        assertTrue(turned.covers(Point(1055, 1100)))
    }

    @Test
    fun aRoundGridHasRingsAndRays() {
        assertEquals(Point(1000, 1060), round.nearest(Point(1005, 1070)))
        assertEquals(Point(1064, 1064), round.nearest(Point(1300, 1290)))
        assertEquals(Point(1000, 1000), round.nearest(Point(1004, 1009)))
        assertTrue(round.covers(Point(1060, 1060)))
        assertFalse(round.covers(Point(1060, 960)))
        assertEquals(Angle.ZERO, round.rotationAt(round.at))
        assertEquals(-90.0, round.rotationAt(Point(1000, 1050)).degrees)
        assertEquals(square.rotation, square.rotationAt(Point(1000, 1050)))
    }

    @Test
    fun aGridWithoutLinesHoldsNothing() {
        val p = Point(1012, 1015)
        assertEquals(p, square.copy(pitch = LocalGrid.Square(Point(100, 100), Point.ZERO)).nearest(p))
        assertEquals(p, round.copy(pitch = LocalGrid.Polar(100, Angle.HALF, 0, Angle.ZERO)).nearest(p))
    }

    @Test
    fun theGridOfTheHighestPriorityCounts() {
        val board = Board().edited {
            add(square)
            add(round)
        }
        val p = Point(1010, 1010)
        assertEquals(round.id, board.gridAt(p) { true }?.id, "it is the smaller one")
        val raised = Board().edited {
            add(square.copy(priority = 1))
            add(round.copy(guidesTracks = false))
        }
        assertEquals(square.id, raised.gridAt(p) { true }?.id)
        assertEquals(null, raised.gridAt(Point(1000, 1090), LocalGrid::guidesTracks))
    }
}
