package dittotrace.schematic.checks

import dittotrace.model.Severity
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Symbol
import dittotrace.schematic.connectivity.NetChainFinder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks through chains of nets. */
class NetChainChecksTest {
    private val conflicts = arrayOf(Check.PIN_CONFLICT, Check.PIN_CONFLICT_WARNING)

    /** With every chain that there could be. */
    private fun chained(name: String) = kicadProject(name).also { project ->
        val chains = NetChainFinder().find(PlacedSymbols(project.schematic), project.nets)
        project.schematic = project.schematic.withNetChains(chains.possible.mapIndexed { i, found -> found.chain.copy(name = "S$i") })
    }

    @Test
    fun pinsOnTheNetsOfAChainAreCompared() {
        val project = chained("erc_net_chain_pin_to_pin")
        assertEquals(3, project.find(*conflicts).size)
        val rules = PinRules.USUAL.with(PinType.OUTPUT, PinType.OUTPUT, Severity.ERROR)
        project.settings = only(Check.PIN_CONFLICT).copy(pinRules = rules)
        assertTrue(project.find().isNotEmpty())
        val driver = project.items<Symbol>(project.schematic.hierarchy.places[0]).first()
        project.edit(project.schematic.hierarchy.places[0], driver.id) { null }
        assertEquals(project.findAnew(), project.find())
    }

    @Test
    fun aNetOfAChainCanGivePowerToTheOthers() {
        assertEquals(0, chained("erc_net_chain_input_power_driven").find(Check.POWER_NOT_DRIVEN).size)
    }

    @Test
    fun theChainsOfAFileAreChecked() {
        val names =
            listOf(
                "drc_net_chain_tuning_profiles/test_drc_net_chain_tuning_profiles",
                "issue25065/issue25065",
                "net_chain_bridging_tuning_profiles",
            )
        for (name in names) {
            val found = kicadProject(name, folder = "qa/data/pcbnew").find(*conflicts)
            assertEquals(2, found.count { " via net chain " in it.text }, name)
        }
    }
}
