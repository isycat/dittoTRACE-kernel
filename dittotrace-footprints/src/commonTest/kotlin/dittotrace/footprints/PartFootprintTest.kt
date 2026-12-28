package dittotrace.footprints

import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.files.FootprintFormat
import dittotrace.board.files.readFootprint
import dittotrace.board.files.writeFootprint
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.model.Layer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PartFootprintTest {
    private fun usual(name: String, wish: FootprintWish = FootprintWish()) = UsualParts.all.getValue(name).footprint(wish, Random(1))

    private fun Footprint.pad(number: String): Pad = pads.first { it.number == number }

    private fun Footprint.on(layer: Layer) = drawings.filterIsInstance<BoardShape>().filter { it.layer == layer }

    private val Pad.size get() = stack.main.size

    @Test
    fun padsAreThoseOfTheLibrariesOfKicad() {
        val resistor = usual("0603")
        assertEquals("R_0603_1608Metric", resistor.source.name)
        val soic = usual("SOIC-8")
        assertEquals("SOIC-8_3.9x4.9mm_P1.27mm", soic.source.name)
        assertEquals(8, soic.pads.size)
        assertEquals(Point(-2_475_000, -1_905_000), soic.pad("1").at)
        assertEquals(Point(1_950_000, 600_000), soic.pad("1").size)
        assertEquals(Point(2_475_000, -1_905_000), soic.pad("8").at)
    }

    @Test
    fun pinsAreCountedPastPlacesThatHaveNone() {
        val sot = usual("SOT-23")
        assertEquals(listOf("1", "2", "3"), sot.pads.map { it.number })
        assertEquals(0, sot.pad("3").at.y)
        assertTrue(sot.pad("3").at.x > 0)
        val numbered = (UsualParts.sided.getValue("SOT-23-5")).copy(absentHaveNumbers = true).footprint()
        assertEquals(listOf("1", "2", "3", "4", "6"), numbered.pads.map { it.number })
    }

    @Test
    fun moreRoomForSolderMakesLargerPads() {
        val (least, nominal, most) = Density.entries.map { usual("SOIC-8", FootprintWish(density = it)).pad("1").size }
        assertTrue(least.x < nominal.x && nominal.x < most.x)
    }

    @Test
    fun silkKeepsAwayFromPadsAndShowsPinOne() {
        for ((name, shape) in UsualParts.all) {
            val footprint = shape.footprint(random = Random(1))
            val silk = footprint.on(Layer.FRONT_SILK)
            // The pads of the smallest chip leave no room for any.
            assertEquals(name != "0201", silk.isNotEmpty(), name)
            val style = if (name == "0402") FootprintStyle(silkGap = 100_000) else FootprintStyle.USUAL
            val cut = footprint.withSilkOffPads(style).on(Layer.FRONT_SILK)
            assertEquals(silk.map { it.graphic }, cut.map { it.graphic }, name)
            assertEquals(shape !is ChipShape, silk.any { it.figure is Figure.Polygon }, name)
            assertEquals(1, footprint.on(Layer.FRONT_COURTYARD).size, name)
        }
    }

    @Test
    fun everyUsualPartIsSavedAndReadAgain() {
        for ((name, shape) in UsualParts.all) {
            val footprint = shape.footprint(random = Random(1))
            val saved = writeFootprint(footprint, FootprintFormat.KICAD_9)
            assertEquals(footprint.pads.size, readFootprint(saved).value.pads.size, name)
        }
    }

    @Test
    fun exposedPadsHaveWindowsInThePasteAndVias() {
        val shape = UsualParts.sided.getValue("QFN-32 5x5")
        val field = checkNotNull(shape.exposed).copy(vias = ThermalVias(3, 3))
        val footprint = shape.copy(exposed = field).footprint()
        assertEquals("QFN-32-1EP_5x5mm_P0.5mm_EP3.45x3.45mm_ThermalVias", footprint.source.name)
        val under = footprint.pads.filter { it.number == "33" }
        assertEquals(9, under.count { it.kind == Pad.Kind.PLATED_HOLE })
        val windows = footprint.pads.filter { it.number.isEmpty() }
        assertEquals(9, windows.size)
        val covered = windows.sumOf { it.size.x.toDouble() * it.size.y } / (3.45e6 * 3.45e6)
        assertTrue(covered in 0.6..0.7, "$covered")
    }

    @Test
    fun padsThatMeetAtACornerAreCutThere() {
        val shape = UsualParts.sided.getValue("QFN-16 3x3").copy(pitch = 650_000, exposed = null)
        val footprint = shape.footprint()
        assertEquals(setOf(PadShape.Corner.TOP_RIGHT), footprint.pad("1").stack.main.chamfered)
        assertEquals(setOf(PadShape.Corner.BOTTOM_RIGHT), footprint.pad("4").stack.main.chamfered)
        assertEquals(setOf(PadShape.Corner.TOP_LEFT), footprint.pad("5").stack.main.chamfered)
        assertEquals(emptySet(), footprint.pad("2").stack.main.chamfered)
    }

    @Test
    fun ballsAreNamedByRowAndColumn() {
        val grid = GridShape("BGA", Measure(6_000_000), Measure(6_000_000), 10, 10, Point(550_000, 550_000), 300_000, absent = setOf("A1"))
        val footprint = grid.footprint()
        assertEquals("BGA-99_6x6mm_Layout10x10_P0.55mm", footprint.source.name)
        assertEquals("A2", footprint.pads.first().number)
        assertEquals("K10", footprint.pads.last().number)
    }

    @Test
    fun pinsThroughTheBoardGetHoles() {
        val dip = usual("DIP-8")
        assertEquals("DIP-8_W7.62mm", dip.source.name)
        assertEquals(Point(7_620_000, 7_620_000), dip.pad("5").at)
        assertEquals(Footprint.Mounting.THROUGH_HOLE, dip.mounting)
        assertTrue(dip.pads.all { it.kind == Pad.Kind.PLATED_HOLE && it.size.x > checkNotNull(it.stack.drill).size.x })
        assertEquals("PinHeader_2x03_P2.54mm", usual("Pin header 2x3").source.name)
    }

    @Test
    fun lengthsAreReadAsDatasheetsWriteThem() {
        assertEquals(Measure(3_800_000, 3_900_000, 4_000_000), Measure.parse("3.9 ± 0.1 mm"))
        assertEquals(Measure(3_800_000, 3_900_000, 4_000_000), Measure.parse("3,8 - 4,0"))
        assertEquals(Measure(3_700_000, 3_900_000, 4_000_000), Measure.parse("3.9 +0.1/-0.2"))
        assertEquals(Measure(1_270_000), Measure.parse("50 mil"))
        assertNotNull(Measure.parse("1.35...1.75"))
        for (text in listOf("", "about 3", "4.0-3.8", "1-2-3-4")) assertNull(Measure.parse(text), text)
    }
}
