package dittotrace.board

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class PinCountTest {
    private val random = Random(1)

    private fun pad(number: String = "", kind: Pad.Kind = Pad.Kind.SURFACE, layers: LayerSet = LayerSet.of(Layer.FRONT_COPPER)) =
        Pad(Uuid.random(random), number, kind, Point.ZERO, PadStack(PadShape()), layers)

    private fun footprint(pads: List<Pad>, layers: LayerSet? = null) =
        Footprint(Uuid.random(random), LibraryId("", ""), Layer.FRONT_COPPER, pads = pads, stackup = layers)

    private fun pins(vararg numbers: String) = footprint(numbers.map { pad(it) }).pinCount

    @Test
    fun holesAndOpeningsHaveNoNumber() {
        assertEquals(false, pad(kind = Pad.Kind.HOLE).canHaveNumber)
        assertEquals(false, pad(layers = LayerSet.of(Layer.FRONT_PASTE)).canHaveNumber)
        assertEquals(true, pad().canHaveNumber)
    }

    @Test
    fun padsWithNumbersArePins() {
        assertEquals(5, pins("1", "2", "33", "AA12", "BC35", "AAA1", "MP", "MP1a"))
        val usb = arrayOf("A1_B12", "A4_B9", "B8", "A5", "B7", "A6", "A7", "B6", "A8", "B5", "B4_A9", "B1_A12", "S1", "S1", "S1")
        assertEquals(17, pins(*usb))
    }

    @Test
    fun platedHolesGoThroughAllCopper() {
        val pads = listOf(pad(kind = Pad.Kind.PLATED_HOLE, layers = LayerSet.copper(2)), pad())
        val copper = LayerSet.copper(4)
        assertEquals(listOf(copper, LayerSet.of(Layer.FRONT_COPPER)), footprint(pads).fittedTo(copper).pads.map { it.layers })
        assertEquals(pads, footprint(pads, copper).fittedTo(copper).pads)
    }

    @Test
    fun lockedMembersHoldAGroupButNotAFootprint() {
        val text =
            BoardText(Uuid.random(random), StyledText("R1", TextFormat(Point(1000, 1000))), Point.ZERO, Layer.FRONT_SILK, isLocked = true)
        val plain = footprint(emptyList()).copy(
            fields = listOf(FootprintField(FootprintField.REFERENCE, text)),
            drawings = listOf(text.copy(id = Uuid.random(random))),
        )
        fun held(vararg members: BoardItem): Boolean {
            val group = Group(Uuid.random(random), "", members.map { it.id })
            val outer = Group(Uuid.random(random), "", listOf(group.id))
            val board = Board().edited { (members.toList() + group + outer).forEach(::add) }
            return board.isHeld(board.handles.getValue(outer.id))
        }
        assertEquals(false, Board().edited { add(plain) }.isHeld(0))
        assertEquals(false, held(plain))
        assertEquals(true, held(plain, text))
        assertEquals(true, held(plain.copy(isLocked = true)))
    }
}
