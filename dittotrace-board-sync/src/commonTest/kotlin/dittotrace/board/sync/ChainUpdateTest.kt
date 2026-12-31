package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Net
import dittotrace.model.Uuid
import dittotrace.nets.NetClasses
import kotlin.test.Test
import kotlin.test.assertEquals

/** What KiCad's tests check of the chains of a board when it is updated. */
class ChainUpdateTest {
    private val parts = component("R1", 1) + component("R2", 2) + component("R3", 3)
    private val nets = net("Net1", "R1.1", "R2.1") + net("Net2", "R2.2") + net("Net3", "R3.1")
    private val plain = board(
        resistor("R1", "1" to "Net1", symbol = 1) + resistor("R2", "1" to "Net1", "2" to "Net2", symbol = 2) +
            resistor("R3", "1" to "Net3", symbol = 3),
    )

    private fun pad(reference: String): Uuid = plain.footprint(reference).pads.first().id

    private fun chained(vararg nets: Net): Board = plain.copy(
        nets = plain.nets.edited { for (net in nets) set(checkNotNull(plain.nets.find(net.name)), net) },
    )

    private fun Board.update(chain: String, members: List<String>, vararg ends: String): BoardUpdate {
        val pins = ends.joinToString("") { "(terminal_pin (ref \"${it.substringBefore('.')}\") (pin \"${it.substringAfter('.')}\"))" }
        val nets = members.joinToString("") { "(member (net \"$it\"))" }
        val chains = if (members.isEmpty()) "" else "(net_chains (net_chain (name \"$chain\") (members $nets) (terminal_pins $pins)))"
        return updatedBy(netlist(parts, this@ChainUpdateTest.nets, chains))
    }

    private fun Board.net(name: String): Net = nets[checkNotNull(nets.find(name))]

    private fun check(board: Board, vararg nets: Net) = assertEquals(nets.toList(), nets.map { board.net(it.name) })

    @Test
    fun endsBelongToTheNetsOfTheirPads() {
        val all = listOf("Net1", "Net2", "Net3")
        val wanted = arrayOf(Net("Net1", "BUS", pad("R1"), null), Net("Net2", "BUS", null, null), Net("Net3", "BUS", null, pad("R3")))
        check(plain.update("BUS", all, "R1.1", "R3.1").board, *wanted)
        val everywhere = chained(*all.map { Net(it, "BUS", pad("R1"), pad("R3")) }.toTypedArray())
        check(everywhere.update("BUS", all, "R1.1", "R3.1").board, *wanted)
        check(plain, Net("Net1"), Net("Net2"), Net("Net3"))
    }

    @Test
    fun anEndThatIsNotGivenStays() {
        val old = chained(Net("Net1", "BUS"), Net("Net3", "BUS", null, pad("R3")))
        check(
            old.update("BUS", listOf("Net1", "Net3"), "R1.1").board,
            Net("Net1", "BUS", pad("R1"), null),
            Net("Net3", "BUS", null, pad("R3")),
        )
    }

    @Test
    fun endsGoWithTheirChain() {
        val old = chained(Net("Net1", "OLD", pad("R1"), null), Net("Net3", "OLD", null, pad("R3")))
        val removed = old.update("", emptyList())
        check(removed.board, Net("Net1"), Net("Net3"))
        assertEquals(2, removed.warningCount)
        check(old.update("NEW", listOf("Net1")).board, Net("Net1", "NEW"), Net("Net3"))
        check(old.update("OLD", listOf("Net1", "Net3")).board, old.net("Net1"), old.net("Net3"))
    }

    @Test
    fun classesOfChainsFollowTheNetlist() {
        fun chain(number: Int) =
            "(net_chain (name \"CHAIN_$number\") (net_class \"NC_$number\") (net_chain_class \"CC_$number\") (members (member (net \"Net$number\"))))"
        val both = NetClasses(labels = mapOf("Net3" to setOf("NC_3"))).withChainsOf(netlist(rest = "(net_chains ${chain(1)} ${chain(2)})"))
        assertEquals(mapOf("CHAIN_1" to "NC_1", "CHAIN_2" to "NC_2"), both.chainNetClasses)
        assertEquals(mapOf("CHAIN_1" to "CC_1", "CHAIN_2" to "CC_2"), both.chainClasses)
        val one = both.withChainsOf(netlist(rest = "(net_chains ${chain(2)})"))
        assertEquals(mapOf("CHAIN_2" to "NC_2"), one.chainNetClasses)
        assertEquals(both.labels, one.labels)
    }
}
