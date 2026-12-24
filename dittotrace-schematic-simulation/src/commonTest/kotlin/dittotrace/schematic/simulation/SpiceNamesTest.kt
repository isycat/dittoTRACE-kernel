package dittotrace.schematic.simulation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpiceNamesTest {
    @Test
    fun givesEachNameOnce() {
        val names = FreshNames()
        assertEquals(
            listOf("model_A", "model_A#1", "model_A#2", "model_B"),
            listOf("model_A", "model_A", "model_A", "model_B").map(names::fresh),
        )
        assertEquals("model_A#1#1", names.fresh("model_A#1"))
    }

    @Test
    fun namesNetsAsSpiceReadsThem() {
        val names =
            mapOf(
                "/amp/OUT" to "/amp/OUT",
                "/amp/GND" to "GND",
                "/amp/0" to "0",
                "Net-(R1-Pad2)" to "Net-_R1-Pad2_",
                "/~{CLK}" to "/_CLK",
                "/V_{OUT}" to "/VOUT",
                "/D[0]" to "/D_0_",
                "/{slash}foo" to "/root/foo",
                "/{slash}GND" to "/root/GND",
            )
        assertEquals(names, names.mapValues { spiceName(it.key) })
    }

    @Test
    fun fillsNodesIntoAPattern() {
        fun fill(pattern: String, vararg nets: String) = NodePattern.parse(pattern)?.fill(nets.toList())
        assertEquals(listOf("%vd[ a ", " b ]", "~ c "), fill("%vd[? ?] ~?", "a", "b", "c"))
        assertEquals(listOf("[ a ", "~ b ]", "%v c "), fill("[? ~?] ( %v ? )", "a", "b", "c"))
        assertNull(fill("??", "a"))
        for (wrong in listOf("", "%x?", "[?", "?]", "[[?]?]", "~~?", "%vd?", "%v", "~", "~%d?", "a?")) {
            assertNull(
                NodePattern.parse(wrong),
                wrong,
            )
        }
    }

    @Test
    fun knowsInstructionsForSpice() {
        for (text in listOf(".tran 1u 1m", "notes\n.options reltol=1", "K1 L1 L2 0.9", ".OP")) assertTrue(isForSpice(text), text)
        for (text in listOf("transient", ".transistor", "K1 L1 L2", "Keep L1 away", "K1 R1 L2 1")) assertFalse(isForSpice(text), text)
        assertTrue(isCommand(".tran 1u 1m"))
        assertFalse(isCommand(".param a=1"))
    }
}
