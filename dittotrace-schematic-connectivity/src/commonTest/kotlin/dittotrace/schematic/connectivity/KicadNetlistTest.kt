package dittotrace.schematic.connectivity

import dittotrace.testkit.kicadText
import kotlin.test.Test
import kotlin.test.assertEquals

/** The nets of KiCad's own test schematics, against the netlists that KiCad keeps with them. */
class KicadNetlistTest {
    private val part = Regex(
        """\(net\s+\(code\s+"?\d+"?\)\s+\(name\s+"((?:[^"\\]|\\.)*)"\)|\(node\s+\(ref\s+"((?:[^"\\]|\\.)*)"\)\s+\(pin\s+"((?:[^"\\]|\\.)*)"\)""",
    )

    private fun expected(text: String): Map<String, Set<String>> {
        val nets = HashMap<String, MutableSet<String>>()
        var pins: MutableSet<String>? = null
        for (match in part.findAll(text)) {
            val (net, reference, pin) = match.destructured
            if (match.value.startsWith("(node")) {
                checkNotNull(pins) += "$reference.$pin"
            } else {
                pins = nets.getOrPut(net.replace("\\\\", "\\")) { HashSet() }
            }
        }
        return nets
    }

    private fun check(name: String) {
        val schematic = kicadSchematic("netlists/$name/$name")
        val nets = netsOf(schematic).pinsByNet(schematic)
        val expected = expected(kicadText("$DATA/netlists/$name/$name.net"))
        val other = (nets.keys + expected.keys).filter { nets[it] != expected[it] }.sorted()
        assertEquals(emptyList(), other.map { "$it: ${expected[it]?.sorted()} but ${nets[it]?.sorted()}" })
    }

    @Test
    fun globalLabelsNameNetsOfLocalOnes() = check("test_global_promotion")

    @Test
    fun globalLabelsNameNetsOfLocalOnesThroughSheets() = check("test_global_promotion_2")

    @Test
    fun aLargeSchematicWithBuses() = check("video")

    @Test
    fun oneFileOnManySheets() = check("complex_hierarchy")

    @Test
    fun vectorsOfOneNameOnManySheets() = check("weak_vector_bus_disambiguation")

    @Test
    fun junctionsOnBuses() = check("bus_junctions")

    @Test
    fun sheetPinsThatNameNoNet() = check("test_hier_renaming")

    @Test
    fun noConnects() = check("noconnects")

    @Test
    fun aliasesWithPrefix() = check("prefix_bus_alias")

    @Test
    fun groupsMatchByName() = check("group_bus_matching")

    @Test
    fun hierarchicalLabelsAtTheTop() = check("top_level_hier_pins")

    @Test
    fun busEntries() = check("bus_entries")

    @Test
    fun noConnectsAcrossSheets() = check("test_hier_no_connect")

    @Test
    fun busesThatMeet() = check("bus_connection")

    @Test
    fun issue14657() = check("issue14657")

    @Test
    fun aliasesAcrossSheets() = check("hierarchy_aliases")

    @Test
    fun issue14818() = check("issue14818")

    @Test
    fun issue16003() = check("issue16003")

    @Test
    fun issue16439() = check("issue16439")

    @Test
    fun componentClasses() = check("component_classes")

    @Test
    fun componentClassesAcrossSheets() = check("hierarchical_component_classes")

    @Test
    fun pinsJoinedInTheirSymbol() = check("jumpers")
}
