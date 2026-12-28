package dittotrace.footprint.checks

import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.anchoredAt
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.LeastSizes
import dittotrace.footprints.ChipShape
import dittotrace.footprints.UsualParts
import dittotrace.footprints.footprint
import dittotrace.footprints.withSilk
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FootprintInspectionTest {
    private val part = UsualParts.sided.getValue("SOIC-8").footprint(random = Random(1))

    private fun Footprint.without(layer: Layer) = copy(drawings = drawings.filter { (it as? BoardShape)?.layer != layer })

    private fun Footprint.changed(number: String, change: (dittotrace.board.Pad) -> dittotrace.board.Pad) =
        copy(pads = pads.map { if (it.number == number) change(it) else it })

    /** The one fault of [footprint], which its fix has to mend. */
    private fun only(footprint: Footprint, wish: InspectionWish = InspectionWish()): FootprintFault {
        val fault = footprint.inspected(wish).single()
        fault.fix?.let { assertEquals(emptyList(), it.result.inspected(wish), fault.text) }
        return fault
    }

    @Test
    fun usualPartsHaveNoFaults() {
        for ((name, shape) in UsualParts.all) assertEquals(emptyList(), shape.footprint().inspected().map { it.text }, name)
    }

    @Test
    fun aCourtyardIsMissed() {
        val fault = only(part.without(Layer.FRONT_COURTYARD))
        assertEquals(BoardCheck.MISSING_COURTYARD, fault.check)
        assertEquals("Draw the courtyard", fault.fix?.title)
    }

    @Test
    fun pinOneHasToBeShown() {
        val unmarked = part.copy(
            drawings = part.drawings.filter {
                it !is BoardShape || it.layer != Layer.FRONT_SILK ||
                    !it.graphic.isFilled()
            },
        )
        assertEquals(FootprintFault.Kind.NO_PIN_MARK, only(unmarked).kind)
    }

    private fun dittotrace.drawing.Graphic.isFilled() = fill.kind != dittotrace.drawing.Fill.Kind.NONE

    @Test
    fun partsThatFitInOneWayOnlyNeedNoMark() {
        val sot = UsualParts.sided.getValue("SOT-23").footprint().without(Layer.FRONT_SILK)
        assertEquals(emptyList(), sot.inspected())
        assertTrue(UsualParts.all.getValue("0603").run { this is ChipShape && footprint().inspected().isEmpty() })
    }

    @Test
    fun aCopiedPadWithTheOldNumberIsFound() {
        val fault = only(part.changed("7") { it.copy(number = "6") })
        assertEquals(FootprintFault.Kind.NUMBER_TWICE, fault.kind)
        assertEquals(part.pads.map { it.number }, fault.fix?.result?.pads?.map { it.number })
        assertEquals(FootprintFault.Kind.NO_NUMBER, only(part.changed("3") { it.copy(number = "") }).kind)
    }

    @Test
    fun padsAreHeldAgainstThePinsOfTheSymbol() {
        val pins = (1..9).map { "$it" }.toSet() - "2"
        val faults = part.inspected(InspectionWish(pins))
        assertEquals(listOf(FootprintFault.Kind.PIN_WITHOUT_PAD, FootprintFault.Kind.PAD_WITHOUT_PIN), faults.map { it.kind })
        assertEquals("Pin 9 of the symbol has no pad", faults.first().text)
    }

    @Test
    fun theOriginIsInTheMiddle() {
        val moved = part.anchoredAt(Point(1_000_000, 0)).copy(transform = Transform())
        assertEquals(FootprintFault.Kind.OFF_CENTER, only(moved).kind)
    }

    @Test
    fun padsNeedPasteAndAnOpening() {
        assertEquals(FootprintFault.Kind.NO_PASTE, only(part.changed("3") { it.copy(layers = it.layers - Layer.FRONT_PASTE) }).kind)
        val covered = part.changed("3") { it.copy(layers = LayerSet.of(Layer.FRONT_COPPER)) }
        assertEquals(FootprintFault.Kind.NO_MASK_OPENING, covered.inspected().single().kind)
    }

    @Test
    fun silkOverPadsIsCutBack() {
        val outline = part.withSilk(Box(-2_500_000, -2_450_000, 2_500_000, 2_450_000))
        val lines = part.drawings.filterIsInstance<BoardShape>().first { it.layer == Layer.FRONT_FABRICATION }
        val over = outline.copy(
            drawings =
            part.drawings + lines.copy(id = part.id, layer = Layer.FRONT_SILK, graphic = lines.graphic.moved(Point(-900_000, 0))),
        )
        val faults = over.inspected()
        assertTrue(faults.isNotEmpty() && faults.all { it.check == BoardCheck.SILK_OVER_MASK }, "$faults")
        assertEquals(emptyList(), faults.first().fix?.result?.inspected())
    }

    @Test
    fun theLimitsOfTheBoardCount() {
        val fine = UsualParts.sided.getValue("LQFP-48").footprint()
        val faults = fine.inspected(InspectionWish(limits = LeastSizes(clearance = 250_000)))
        assertTrue(faults.isNotEmpty() && faults.all { it.check == BoardCheck.CLEARANCE })
    }

    @Test
    fun aKindThatIsNotThatOfThePadsIsFound() {
        assertEquals(BoardCheck.FOOTPRINT_TYPE_MISMATCH, only(part.copy(mounting = Footprint.Mounting.THROUGH_HOLE)).check)
    }
}
