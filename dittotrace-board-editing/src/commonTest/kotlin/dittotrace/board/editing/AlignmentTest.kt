package dittotrace.board.editing

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TurnOver
import dittotrace.board.files.readFootprint
import dittotrace.board.flipped
import dittotrace.board.moved
import dittotrace.board.rotated
import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.normalized
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** What KiCad's tests check of how a new footprint is put over an old one. */
class AlignmentTest {
    private fun points(vararg xy: Int) = xy.toList().chunked(2) { (x, y) -> Point(x, y) }

    /** As KiCad says it: how to get from [b] to [a]. */
    private fun check(a: List<Point>, b: List<Point>, turn: Angle, shift: Point) = assertEquals(Alignment(turn, shift), Alignment.of(b, a))

    @Test
    fun pointsAreAligned() {
        check(points(0, 0, 0, 1000), points(0, 0, 0, 1000), Angle.ZERO, Point.ZERO)
        check(points(0, 0, 1000, 0), points(0, 0, 0, 1000), Angle.QUARTER, Point.ZERO)
        check(points(0, 0, 1000, 0), points(0, 0, 1000, 10), Angle.ZERO, Point(0, -5))
        check(
            points(-1000, -500, -1000, 500, 1000, -500, 1000, 500),
            points(500, 2000, 1500, 2000, 500, 0, 1500, 0),
            Angle.THREE_QUARTER,
            Point(1000, -1000),
        )
    }

    @Test
    fun fewPointsThatMovedDoNotCount() {
        check(points(0, 0, 1000, 0, 0, 1000, 1000, 1000), points(0, 0, 1000, 10, 0, 1000, 1000, 1000), Angle.ZERO, Point.ZERO)
        val narrow = points(0, -1000, 0, 0, 0, 1000, 1000, -1000, 1000, 0, 1000, 1000)
        val wide = points(0, -1000, 0, 0, 0, 1000, 1100, -1000, 1100, 0, 1100, 1000)
        check(narrow, wide, Angle.ZERO, Point(-50, 0))
    }

    private val atPin = pads(0, 0, 0, 1000, 2000, 0, 2000, 1000)
    private val atMiddle = pads(-1000, -500, -1000, 500, 1000, -500, 1000, 500)
    private val turned = pads(0, 0, 1000, 0, 0, -2000, 1000, -2000)
    private val turnedAtMiddle = pads(-500, 1000, 500, 1000, -500, -1000, 500, -1000)
    private val without4 = pads(0, 0, 0, 1000, 2000, 0)
    private val with4Moved = pads(0, 0, 0, 1000, 2000, 0, 2100, 1000)
    private val widened = pads(0, 0, 0, 1000, 2400, 0, 2400, 1000)
    private val withTabs = atPin + listOf("MP" to Point(-1000, 500), "MP" to Point(3000, 500))

    private fun pads(vararg xy: Int) = points(*xy).mapIndexed { i, at -> "${i + 1}" to at }

    private fun footprint(pads: List<Pair<String, Point>>) = Footprint(
        id = Uuid.random(),
        source = LibraryId("Test", "DIP4"),
        layer = Layer.FRONT_COPPER,
        pads = pads.map { (number, at) ->
            Pad(Uuid.random(), number, Pad.Kind.SURFACE, at, PadStack(PadShape()), LayerSet.of(Layer.FRONT_COPPER))
        },
    )

    private fun check(old: List<Pair<String, Point>>, new: List<Pair<String, Point>>, shift: Point, turn: Angle) {
        val placed = footprint(old)
        for (footprint in listOf(placed, placed.rotated(Point.ZERO, Angle.EIGHTH) as Footprint)) {
            val exchanged = footprint.exchangedFor(footprint(new), FootprintExchange(alignsPads = true), copperLayers = 2)
            assertEquals(footprint.transform.apply(shift), exchanged.at)
            assertEquals((footprint.transform.rotation + turn).normalized(), exchanged.transform.rotation)
        }
    }

    @Test
    fun footprintsAreAlignedByTheirPads() {
        assertNull(footprint(emptyList()).alignment(footprint(emptyList())))
        check(atPin, atMiddle, Point(1000, 500), Angle.ZERO)
        check(atPin, turned, Point.ZERO, Angle.THREE_QUARTER)
        check(atPin, turnedAtMiddle, Point(1000, 500), Angle.THREE_QUARTER)
        check(atPin, without4, Point.ZERO, Angle.ZERO)
        check(atPin, with4Moved, Point.ZERO, Angle.ZERO)
        check(atPin, widened, Point(-200, 0), Angle.ZERO)
        check(atPin, withTabs, Point.ZERO, Angle.ZERO)
    }

    @Test
    fun aFootprintIsAlignedWithItself() {
        for (pads in listOf(atPin, atMiddle, turned, turnedAtMiddle, without4, with4Moved, widened, withTabs)) {
            val footprint = footprint(pads)
            assertEquals(Alignment(Angle.ZERO, Point.ZERO), footprint.alignment(footprint))
            assertEquals(
                Alignment(Angle.ZERO, Point.ZERO),
                footprint.flipped(Point.ZERO, TurnOver(Flip.LEFT_RIGHT, 2)).alignment(footprint),
            )
        }
    }

    private fun library(name: String) = readFootprint(kicadFile("qa/data/pcbnew/exchange_pad_changes.pretty/$name.kicad_mod")).value

    private fun Footprint.onBack(): Footprint {
        val at = Point(25_400_000, 12_700_000)
        return (moved(at) as Footprint).flipped(at, TurnOver(Flip.LEFT_RIGHT, 2)).rotated(at, Angle.QUARTER) as Footprint
    }

    @Test
    fun padsThatMoveAreCounted() {
        val long = library("R_Axial_DIN0207_L6.3mm_D2.5mm_P10.16mm_Horizontal")
        assertFalse(long.onBack().padChanges(long).isAny)
        val short = library("R_Axial_DIN0207_L6.3mm_D2.5mm_P7.62mm_Horizontal")
        assertEquals(PadChanges(moved = 1, added = 0, removed = 0), long.onBack().padChanges(short))
    }

    @Test
    fun padsOfOneNumberArePairedByTheirPlaces() {
        val plain = library("HSOP-8-1EP_3.9x4.9mm_P1.27mm_EP2.3x2.3mm")
        assertFalse(plain.onBack().padChanges(plain).isAny)
        val withVias = library("HSOP-8-1EP_3.9x4.9mm_P1.27mm_EP2.3x2.3mm_ThermalVias")
        assertEquals(PadChanges(moved = 0, added = 5, removed = 0), plain.onBack().padChanges(withVias))
    }
}
