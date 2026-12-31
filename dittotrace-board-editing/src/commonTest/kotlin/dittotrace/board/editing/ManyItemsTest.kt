package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardText
import dittotrace.board.Drill
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TrackSegment
import dittotrace.board.UnusedRings
import dittotrace.board.Via
import dittotrace.board.find
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ManyItemsTest {
    private var count = 1L

    private fun nextId() = Uuid(1, count++)

    private fun via(width: Int, drill: Int = 200_000) =
        Via(nextId(), Point.ZERO, PadStack(PadShape(size = Point(width, width)), Drill(Point(drill, drill))))

    private fun track(width: Int) = TrackSegment(nextId(), Point.ZERO, Point(5, 5), width, Layer.FRONT_COPPER)

    private fun field(name: String, value: String) =
        FootprintField(name, BoardText(nextId(), StyledText(value, TextFormat(Point(1, 1))), Point.ZERO, Layer.FRONT_SILK))

    private fun pad(kind: Pad.Kind) = Pad(nextId(), "1", kind, Point.ZERO, PadStack(PadShape()), LayerSet.of(Layer.FRONT_COPPER))

    private fun footprint(value: String) = Footprint(
        nextId(),
        LibraryId("", ""),
        Layer.FRONT_COPPER,
        pads = listOf(pad(Pad.Kind.PLATED_HOLE), pad(Pad.Kind.SURFACE)),
        fields = listOf(field("Reference", "R1"), field("Value", value)),
    )

    private val board = Board().edited {
        listOf(via(600_000), via(800_000), track(200_000), footprint("1k"), footprint("2k")).forEach(::add)
    }

    private fun bearers(vararg handles: Int) = handles.map { PropertyBearer(ItemKey(it)) }.toSet()

    private fun Outcome<Board>.done(): Board = assertIs<Outcome.Done<Board>>(this).design

    @Test
    fun whatItemsShareIsSaidOnce() {
        val vias = board.sharedProperties(bearers(0, 1))
        assertEquals(SharedValue(200_000, false), vias[ItemProperty.VIA_DRILL])
        assertEquals(SharedValue(null, true), vias[ItemProperty.VIA_DIAMETER])
        assertTrue(ItemProperty.VIA_DRILL !in board.sharedProperties(bearers(0, 2)))
        assertTrue(board.sharedProperties(emptySet()).isEmpty())
    }

    @Test
    fun manyItemsGetOneValue() {
        val changed = SetProperty(bearers(0, 1, 2), ItemProperty.VIA_DIAMETER, 700_000).applyTo(board).done()
        assertEquals(listOf(700_000, 700_000), listOf(0, 1).map { (changed.items[it] as Via).width() })
        assertEquals(board.items[2], changed.items[2])
    }

    @Test
    fun aWrongValueChangesNothing() {
        val small = SetProperty(bearers(0, 1), ItemProperty.VIA_DIAMETER, 100_000).applyTo(board)
        assertEquals(listOf(0, 1), assertIs<Outcome.Refused>(small).items)
        assertIs<Outcome.Refused>(SetProperty(bearers(0), ItemProperty.VIA_DIAMETER, "wide").applyTo(board))
        assertIs<Outcome.Refused>(SetProperty(bearers(2), ItemProperty.VIA_DIAMETER, 700_000).applyTo(board))
    }

    @Test
    fun fieldsAreSetAddedAndTakenAway() {
        val made = SetFields(setOf(3, 4), mapOf("Value" to "10k", "Maker" to "A", "Reference" to null)).applyTo(board).done()
        for (handle in listOf(3, 4)) {
            val fields = (made.items[handle] as Footprint).fields.map { Triple(it.name, it.value, it.isVisible) }
            assertEquals(listOf(Triple("Reference", "R1", true), Triple("Value", "10k", true), Triple("Maker", "A", false)), fields)
        }
        val without = SetFields(setOf(3), mapOf("Maker" to null)).applyTo(made).done()
        assertEquals(2, (without.items[3] as Footprint).fields.size)
        assertIs<Outcome.Refused>(SetFields(setOf(0), mapOf("Value" to "1")).applyTo(board))
    }

    @Test
    fun spareRingsAreFoundAndTakenOut() {
        val spare = board.holesWithSpareRings()
        val pad = PropertyBearer(ItemKey(3, ItemKey.Part.PAD, 0))
        assertEquals(bearers(0, 1) + pad + PropertyBearer(ItemKey(4, ItemKey.Part.PAD, 0)), spare)
        val without = SetProperty(spare, ItemProperty.UNUSED_RINGS, UnusedRings.REMOVE).applyTo(board).done()
        assertTrue(without.holesWithSpareRings().isEmpty())
        assertEquals(UnusedRings.REMOVE, (without.items.find(pad.key) as Pad).stack.unusedRings)
        assertEquals(setOf(pad), board.holesWithSpareRings(setOf(3)))
    }
}
