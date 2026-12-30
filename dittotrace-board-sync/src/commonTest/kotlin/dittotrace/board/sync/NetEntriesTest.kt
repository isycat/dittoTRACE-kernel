package dittotrace.board.sync

import kotlin.test.Test
import kotlin.test.assertEquals

/** What is said of a net by its name goes with it when it gets another. */
class NetEntriesTest {
    private fun nets(vararg nets: Pair<String, String>) = netlist(
        (1..6).joinToString("") { component("R$it", it) },
        nets.joinToString("") { (name, pins) -> net(name, *pins.map { "R$it.1" }.toTypedArray()) },
    )

    private fun renamed(before: List<Pair<String, String>>, after: List<Pair<String, String>>) =
        renamedNets(nets(*before.toTypedArray()), nets(*after.toTypedArray())).associate { it.old to (it.new to it.isNameUsed) }

    @Test
    fun netsAreKnownByTheirPins() {
        val before = listOf("A" to "123", "B" to "456")
        assertEquals(emptyMap(), renamed(before, before))
        assertEquals(mapOf("A" to ("C" to false)), renamed(before, listOf("C" to "123", "B" to "456")))
        assertEquals(mapOf("A" to ("B" to true), "B" to ("A" to true)), renamed(before, listOf("B" to "123", "A" to "456")))
        assertEquals(mapOf("B" to ("A" to false)), renamed(before, listOf("A" to "456")))
        // A net that is one with another has the name of that, and what is said of it.
        assertEquals(emptyMap(), renamed(before, listOf("B" to "123456")))
        assertEquals(emptyMap(), renamed(before, listOf("A" to "123")))
    }
}
