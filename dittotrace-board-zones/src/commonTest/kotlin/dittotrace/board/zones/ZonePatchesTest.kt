package dittotrace.board.zones

import dittotrace.board.Board
import dittotrace.board.TrackSegment
import dittotrace.board.Zone
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.subtract
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ZonePatchesTest {
    private val front = LayerSet.of(Layer.FRONT_COPPER)
    private val aside = Point(MM, 0)

    private fun track(x: Int, net: String) =
        "(segment (start $x 5) (end $x 12) (width 0.3) (layer \"F.Cu\") (uuid \"${nextId()}\") (net \"$net\"))"

    private fun pad(x: Int, net: String) = "(footprint \"P\" (layer \"F.Cu\") (uuid \"${nextId()}\") (at $x 25) " +
        "(pad \"1\" thru_hole circle (at 0 0) (size 2 2) (drill 1) (layers \"*.Cu\") (net \"$net\")))"

    /** A board with a filled zone that has tracks and pads in it. */
    private fun filled(fill: String = ""): RuleBook {
        val more = "(connect_pads (clearance 0.3)) (min_thickness 0.25)"
        val zone = zoneText("0 0, 60 0, 60 40, 0 40", "GND", more = more, fill = fill)
        val book = book(zone + pad(10, "GND") + pad(50, "A") + track(20, "A") + track(40, "B"))
        return book.after(ZoneFiller(book).fill().board)
    }

    /** [book] with one of its tracks 1 mm farther to the right, and the places where that changed something. */
    private fun changed(book: RuleBook): Pair<RuleBook, List<ChangedPlace>> {
        val placed = buildList<PlacedItem> { book.facts.view.forEach { if (it.item is TrackSegment) add(it) } }.first()
        val track = placed.item as TrackSegment
        val moved = track.copy(start = track.start + aside, end = track.end + aside)
        val box = placed.box
        val places = listOf(box, Box(box.left + MM, box.top, box.right + MM, box.bottom)).map { ChangedPlace(it, front) }
        return book.after(book.facts.board.edited { set(placed.key.handle, moved) }) to places
    }

    private fun fillOf(board: Board): PolygonSet = board.all<Zone>().single().fills.getValue(Layer.FRONT_COPPER).polygons

    private fun PolygonSet.without(other: PolygonSet): Double = copy().also { it.subtract(other) }.area / SQUARE_MM

    @Test
    fun aPatchedFillIsThatOfTheWholeZone() {
        val before = filled()
        val (book, places) = changed(before)
        val patched = fillOf(assertNotNull(ZonePatches(book).fill(places)))
        val whole = fillOf(ZoneFiller(book).fill().board)
        assertTrue(fillOf(before.facts.board).without(whole) > 1)
        assertEquals(0.0, patched.without(whole), NEARLY)
        assertEquals(0.0, whole.without(patched), NEARLY)
    }

    @Test
    fun fillsStayWhereNothingIsNear() {
        val book = filled()
        val place = ChangedPlace(Box(100 * MM, 0, 101 * MM, MM), front)
        assertEquals(book.facts.board, ZonePatches(book).fill(listOf(place)))
    }

    @Test
    fun aHatchedZoneTakesAWholeFill() {
        val (book, places) = changed(filled("(mode hatch) (hatch_thickness 1) (hatch_gap 1.5) (hatch_orientation 0)"))
        assertNull(ZonePatches(book).fill(places))
    }

    @Test
    fun aLargeChangeTakesAWholeFill() {
        val place = ChangedPlace(Box(0, 0, 60 * MM, 30 * MM), front)
        assertNull(ZonePatches(filled()).fill(listOf(place)))
    }

    private companion object {
        /** In square millimetres. */
        const val NEARLY = 0.01
    }
}
