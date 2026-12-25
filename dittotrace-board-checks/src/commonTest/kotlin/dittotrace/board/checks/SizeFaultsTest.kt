package dittotrace.board.checks

import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.PadStack
import dittotrace.board.Zone
import dittotrace.board.find
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.RuleFile
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.TextForm
import dittotrace.geometry.AreaIndex
import dittotrace.geometry.Contact
import dittotrace.geometry.Point
import dittotrace.geometry.collides
import dittotrace.geometry.distanceTo
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Holes, rings, lines and texts of the wrong size, on boards of KiCad. */
class SizeFaultsTest {
    @Test
    fun aRingThatAnotherPadCompletesIsWideEnough() {
        val faults = kicadBook("issue24340/issue24340").faults(BoardCheck.ANNULAR_WIDTH)
        assertEquals(1, faults.size)
        assertTrue(faults[0].at.distanceTo(Point(128_600_000, 95_500_000)) > MM / 2)
    }

    @Test
    fun aNetCanHaveSeveralClasses() = assertEquals(2, kicadBook("multinetclasses_drc").filled().faults(BoardCheck.TRACK_WIDTH).size)

    @Test
    fun linesOnSilkscreenAreWideEnough() {
        val book = kicadBook("test_drc_linewidth")
        assertEquals(MM / 5, book.settings.least.silkLineWidth)
        assertEquals(6, book.faults(BoardCheck.LINE_WIDTH).size)
    }

    @Test
    fun theOldNameOfALineWidthIsKnown() {
        val rule = RuleFile.read("(version 1)(rule old (constraint text_thickness (min 0.2mm)))") { LayerSet.NONE }.rules.single()
        assertEquals(ConstraintKind.LINE_WIDTH, rule.constraints.single().kind)
        assertEquals(BoardCheck.LINE_WIDTH, BoardCheck.find("text_thickness"))
    }

    @Test
    fun textsWithoutLettersHaveNoHeight() {
        val book = KicadCase("api_kitchen_sink").book(rules = "(version 1) (rule tall (constraint text_height (min 50mm)))")
        val faults = book.faults(BoardCheck.TEXT_HEIGHT)
        assertTrue(faults.isNotEmpty())
        val shown = faults.map { ((book.facts.view[it.items[0]] as? DrawnItem)?.form as? TextForm)?.text }
        assertTrue(shown.none { it?.isEmpty() == true })
    }

    /** A pad with another shape on each layer is checked on each of them. */
    @Test
    fun aHoleIsReportedOnceForAPadThatIsAlikeOnAllLayers() {
        val case = KicadCase("issue24355/issue24355")
        assertEquals(1, case.book().faults(BoardCheck.HOLE_CLEARANCE).size)
        val changed = case.board.edited {
            case.board.items.forEach { handle, item ->
                if (item !is Footprint) return@forEach
                val pads = item.pads.map { pad ->
                    if (pad.kind != Pad.Kind.HOLE) return@map pad
                    val shape = pad.stack.shapes.values.first()
                    val shapes = case.board.layers.enabled.copper.associateWith { shape }
                    pad.copy(stack = pad.stack.copy(mode = PadStack.Mode.PER_LAYER, shapes = shapes))
                }
                set(handle, item.copy(pads = pads))
            }
        }
        assertEquals(2, case.book(changed).faults(BoardCheck.HOLE_CLEARANCE).size)
    }

    @Test
    fun twoSlotsThatAreTooCloseAreReportedOnce() {
        val book = kicadBook("issue24541/issue24541")
        fun isSlot(key: ItemKey) =
            (book.facts.view[key]!!.item as? Pad)?.let { it.kind == Pad.Kind.HOLE && it.stack.drill?.isSlot == true } == true
        val faults = book.faults(BoardCheck.HOLE_TO_HOLE, BoardCheck.HOLES_AT_ONE_PLACE)
        assertEquals(1, faults.count { fault -> fault.items.size == 2 && fault.items.all(::isSlot) })
    }

    @Test
    fun aFillKeepsItsDistanceFromSlotsAndRoundHoles() {
        val book = kicadBook("issue24799/issue24799").filled()
        val fill = AreaIndex(book.board.all<Zone>().single().fills.getValue(Layer.FRONT_COPPER).polygons)
        var count = 0
        book.facts.view.forEach { item ->
            for (pad in (item as? FootprintItem)?.pads.orEmpty()) {
                if (pad.item.kind != Pad.Kind.HOLE) continue
                val contact = Contact()
                assertTrue(fill.collides(pad.hole!!, 2 * MM, contact))
                assertTrue(contact.distance in MM / 5..MM / 2, "${contact.distance}")
                count++
            }
        }
        assertEquals(2, count)
        assertEquals(0, book.faults(BoardCheck.EDGE_CLEARANCE, BoardCheck.HOLE_CLEARANCE).size)
    }

    @Test
    fun aFootprintWithPadsIsNotToBeScaled() {
        fun pads(vararg scales: Double) = scales.withIndex().joinToString("") { (i, scale) ->
            """(footprint "Test:R" (layer "F.Cu") (transform (translate ${10 * i} 0) (rotate 0) (scale $scale $scale))
                (pad "1" smd rect (at 0 0) (size 1 1) (layers "F.Cu")))"""
        }
        assertEquals(0, book(pads(1.0, 1.0)).faults(BoardCheck.SCALED_FOOTPRINT).size)
        val book = book(pads(1.0, 2.0))
        assertEquals(listOf(Point(10 * MM, 0)), book.faults(BoardCheck.SCALED_FOOTPRINT).map { it.at })
    }
}
