package dittotrace.board.checks

import dittotrace.board.Drill
import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.rules.BoardCheck
import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals

class PadCheckTest {
    private val layers = "(stackup (layer \"F.Cu\") (layer \"In1.Cu\") (layer \"In2.Cu\") (layer \"B.Cu\"))"

    private fun faults(pad: String, stackup: String = layers, change: (Pad) -> Pad = { it }): List<String> {
        val book = book("(footprint \"L:F\" (layer \"F.Cu\") (at 0 0) $stackup (pad \"1\" $pad))")
        val changed = book.board.edited { (get(0) as Footprint).let { set(0, it.copy(pads = it.pads.map(change))) } }
        return book.after(changed).faults(BoardCheck.PADSTACK, BoardCheck.PADSTACK_INVALID).map { it.text }
    }

    private fun check(kind: String, layers: String, vararg expected: String) {
        val names = layers.split(' ').joinToString(" ") { "\"$it\"" }
        val found = faults("$kind rect (at 0 0) (size 1 1) (layers $names)")
        assertEquals(expected.size, found.size, "$kind $layers: $found")
        for (part in expected) assertEquals(1, found.count { part in it }, "$kind $layers: $found")
    }

    @Test
    fun layersHaveToSuitTheKindOfAPad() {
        val many = "more than one copper layer"
        check("smd", "In1.Cu In2.Cu", "has no outer layers", many)
        check("smd", "In2.Cu B.Paste", "has no outer layers")
        check("smd", "F.Paste")
        check("smd", "F.Cu In1.Cu F.Mask F.Paste", many)
        check("smd", "F.Cu B.Cu", many)
        check("smd", "B.Cu F.Mask", "mask layers on different sides")
        check("non_component", "F.Cu")
        check("non_component", "In2.Cu")
        check("non_component", "In1.Cu F.Mask", "cannot have mask or paste")
        check("non_component", "F.Cu In1.Cu", many)
        check("non_component", "F.Mask", "has no copper layers")
    }

    @Test
    fun copperAloneHasNoHole() {
        val found = faults("non_component rect (at 0 0) (size 1 1) (layers \"F.Cu\")") {
            it.copy(stack = it.stack.copy(drill = Drill(Point(500_000, 500_000))))
        }
        assertEquals(1, found.count { "has a hole" in it }, "$found")
        assertEquals(1, found.size)
    }

    @Test
    fun copperOnAnInnerLayerNeedsLayersOfItsOwn() {
        val found = faults("non_component rect (at 0 0) (size 1 1) (layers \"In1.Cu\")", stackup = "")
        assertEquals(1, found.count { "requires a custom footprint stackup" in it }, "$found")
        assertEquals(1, found.size)
    }
}
