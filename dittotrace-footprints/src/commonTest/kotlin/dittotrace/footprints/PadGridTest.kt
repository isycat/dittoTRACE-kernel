package dittotrace.footprints

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PadGridTest {
    private fun usual(name: String) = UsualParts.all.getValue(name).footprint(random = Random(1))

    private fun Footprint.numbers() = pads.filter { it.canHaveNumber }.map { it.number }

    private fun Footprint.pad(number: String): Pad = pads.first { it.number == number }

    @Test
    fun rowsOnTwoSidesAreOneGrid() {
        val grid = usual("SOIC-8").padGrids().single()
        assertEquals(listOf(2, 4), listOf(grid.columns, grid.rows))
        assertEquals(Point(4_950_000, 1_270_000), grid.pitch)
        assertEquals(Point(6_900_000, 4_410_000), grid.span)
        assertEquals(Point(3_000_000, 670_000), grid.gap)
        assertTrue(grid.isFull)
    }

    @Test
    fun rowsOnFourSidesAreTwoGrids() {
        val grids = usual("LQFP-48").padGrids()
        assertEquals(setOf(2 to 12, 12 to 2), grids.map { it.columns to it.rows }.toSet())
        assertEquals(2, usual("QFN-32 5x5").padGrids().size)
    }

    @Test
    fun squarePadsAroundAPartAreStillTwoGrids() {
        val shape = UsualParts.sided.getValue("QFN-32 5x5")
        val square = shape.copy(exposed = null, lands = OwnLands(250_000, 250_000, 4_800_000)).footprint()
        assertEquals(setOf(2 to 8, 8 to 2), square.padGrids().map { it.columns to it.rows }.toSet())
    }

    @Test
    fun placesCanBeEmpty() {
        val grid = usual("SOT-23").padGrids().single()
        assertEquals(listOf(2, 3), listOf(grid.columns, grid.rows))
        assertEquals(3, grid.pads.size)
    }

    @Test
    fun anotherPitchMovesPadsAboutTheMiddle() {
        val before = usual("SOIC-8")
        val after = before.withPitch(before.padGrids().single(), Point(4_000_000, 1_000_000))
        assertEquals(Point(-2_000_000, -1_500_000), after.pad("1").at)
        assertEquals(Point(2_000_000, 1_500_000), after.pad("5").at)
    }

    @Test
    fun padsGrowToTheSideThatIsAskedFor() {
        val before = usual("SOIC-8")
        val grid = before.padGrids().single()
        val size = Point(1_550_000, 700_000)
        val outer = before.withPadSize(grid, size, Kept.OUTER).padGrids().single()
        assertEquals(grid.span.x, outer.span.x)
        assertEquals(size, outer.size)
        val inner = before.withPadSize(grid, size, Kept.INNER).padGrids().single()
        assertEquals(grid.gap.x, inner.gap.x)
        assertEquals(grid.center, inner.center)
    }

    @Test
    fun padsOnTheirSideKeepTheirTurn() {
        val before = usual("SOIC-8").run {
            copy(
                pads = pads.map {
                    it.copy(angle = Angle.QUARTER, stack = it.stack.copy(shapes = it.stack.shapes.mapValues { (_, s) -> s.turned() }))
                },
            )
        }
        val after = before.withPadSize(before.padGrids().single(), Point(2_000_000, 700_000))
        assertEquals(Point(700_000, 2_000_000), after.pad("1").stack.main.size)
        assertEquals(Point(2_000_000, 700_000), after.padGrids().single().size)
    }

    private fun PadShape.turned() = copy(size = Point(size.y, size.x))

    @Test
    fun moreAndFewerPinsAreCountedLikeBefore() {
        val before = usual("SOIC-8")
        val counting = checkNotNull(before.counting())
        assertEquals(Counting.AROUND, counting)
        val grid = before.padGrids().single()
        val more = before.withCounts(grid, 2, 8).renumbered(counting)
        assertEquals(usual("SOIC-16").pads.associate { it.number to it.at }, more.pads.associate { it.number to it.at })
        val fewer = before.withCounts(grid, 2, 3).renumbered(counting)
        assertEquals((1..6).map { "$it" }.toSet(), fewer.numbers().toSet())
        assertEquals(Point(2_475_000, 1_270_000), fewer.pad("4").at)
    }

    @Test
    fun usualPartsAreCountedAsTheySay() {
        for (name in listOf(
            "SOIC-8",
            "SOT-23",
            "SOT-23-5",
            "LQFP-48",
            "QFN-32 5x5",
            "DIP-14",
        )) {
            assertEquals(Counting.AROUND, usual(name).counting(), name)
        }
        assertEquals(Counting.BY_ROW, usual("Pin header 2x5").counting())
        val balls = GridShape("BGA", Measure(6_000_000), Measure(6_000_000), 4, 4, Point(500_000, 500_000), 300_000, absent = setOf("B2"))
        assertEquals(Counting.LETTER_AND_NUMBER, balls.footprint().counting())
    }

    @Test
    fun padsCanBeCountedInOtherWays() {
        val part = usual("SOIC-8")
        assertEquals(listOf("1", "8", "7", "6", "5", "4", "3", "2").sorted(), part.renumbered(Counting.AROUND_CLOCKWISE).numbers().sorted())
        assertEquals(part.pad("8").at, part.renumbered(Counting.AROUND_CLOCKWISE).pad("2").at)
        assertEquals(part.pad("8").at, part.renumbered(Counting.BY_ROW).pad("2").at)
        assertEquals(part.pad("8").at, part.renumbered(Counting.BY_COLUMN).pad("5").at)
        assertEquals(part.pad("7").at, part.renumbered(Counting.LETTER_AND_NUMBER).pad("B2").at)
        assertEquals(part.pad("3").at, part.renumbered(Counting.AROUND, first = 11, prefix = "P").pad("P13").at)
    }

    @Test
    fun theFieldUnderAPartIsCountedLast() {
        val part = usual("QFN-32 5x5").renumbered(Counting.AROUND_CLOCKWISE)
        assertEquals(Point.ZERO, part.pad("33").at)
    }

    @Test
    fun aStrokeNumbersThePadsItGoesOver() {
        val part = usual("SOIC-8")
        val stroke = listOf(part.pad("5").at, part.pad("8").at, part.pad("1").at)
        val order = part.padsAlong(stroke)
        assertEquals(listOf("5", "6", "7", "8", "1").map { part.pad(it).id }, order)
        val renumbered = part.renumbered(order)
        assertEquals(part.pad("5").at, renumbered.pad("1").at)
        assertEquals(part.pad("1").at, renumbered.pad("5").at)
        assertEquals((1..8).map { "$it" }, renumbered.numbers().sorted())
    }

    @Test
    fun padsInDisorderHaveNoCounting() {
        val part = usual("SOIC-8")
        assertNull(part.renumbered(listOf(part.pad("5").id, part.pad("2").id)).counting())
    }
}
