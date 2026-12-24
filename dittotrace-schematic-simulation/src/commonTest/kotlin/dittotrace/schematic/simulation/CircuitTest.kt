package dittotrace.schematic.simulation

import dittotrace.schematic.Attributes
import dittotrace.schematic.FieldKind
import dittotrace.schematic.PowerScope
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import dittotrace.schematic.Variant
import dittotrace.testkit.kicadText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CircuitTest {
    private val requests = SpiceRequests(hasCommands = true)

    private fun lines(text: String) = text.lines().map { it.trimEnd() }

    private fun Circuit.lines(requests: SpiceRequests = this@CircuitTest.requests) = lines(toSpice(requests) { it.substringAfterLast('/') })

    private fun check(name: String) {
        val expected = KICAD_CIRCUITS.getValue(name).trimMargin().lines()
        val circuit = simulated(name).circuit()
        assertEquals(listOf(".title KiCad schematic") + expected + listOf(".end", ""), circuit.lines(), name)
        assertEquals(emptyList(), circuit.problems, name)
    }

    private fun checkAll(vararg names: String) = names.forEach { check("spice_netlists/$it/$it") }

    @Test
    fun isWhatKicadMakesOfSources() = checkAll("rectifier", "rlc", "tlines")

    @Test
    fun isWhatKicadMakesOfModelsFromLibraries() = checkAll("opamp", "npn_ce_amp", "cmos_not")

    @Test
    fun isWhatKicadMakesOfPartsWithAMovingContact() = checkAll("potentiometers", "switches")

    @Test
    fun keepsInstructionsOnTheSheet() = checkAll("directives")

    @Test
    fun isWhatKicadMakesOfFieldsOfVersion6() = checkAll(
        "legacy_pot",
        "legacy_pspice",
        "legacy_rectifier",
        "legacy_sallen_key",
        "legacy_opamp",
        "legacy_laser_driver",
    )

    @Test
    fun hasOneCopyOfAModelForEachUnit() = checkAll("multiunit_repeat_opamp")

    @Test
    fun isWhatKicadMakesOfReportedSchematics() {
        for (name in listOf("issue13591", "issue13431", "issue13112", "issue13162", "issue12505")) check(name)
    }

    @Test
    fun isWhatKicadKeepsToCompareWith() {
        val all = SpiceRequests(savesVoltages = true, savesCurrents = true, savesPowers = true, hasCommands = true)
        for (name in listOf("multiunit_pinmap_split", "fliege_filter")) {
            val expected = lines(kicadText("qa/data/eeschema/spice_netlists/$name/$name.golden"))
            val found = simulated("spice_netlists/$name/$name").circuit().lines(all)
            assertEquals(expected.dropLastWhile { it.isEmpty() }, found.dropLastWhile { it.isEmpty() })
        }
    }

    @Test
    fun joinsThePinsOfAllUnits() {
        val circuit = simulated("spice_netlists/multiunit_pinmap_split/multiunit_pinmap_split").circuit()
        val nets = "Net-_U1C-V+_ Net-_U1C-V-_ Net-_U1A-+_ Net-_U1A--_ /out Net-_U1B-+_ Net-_U1A--_ Net-_C2-Pad1_"
        assertEquals("XU1 $nets uopamp_lvl2_2x\n", circuit.item("U1")?.itemLines())
    }

    @Test
    fun tellsUnitsAndTheirPinsApart() {
        val design = simulated("spice_netlists/multiunit_repeat_opamp/multiunit_repeat_opamp")
        val source = design.source()
        val libraries = dittotrace.simulation.ModelLibraries(design.files)
        val units = PartUnits(source, SymbolModels(source.texts, libraries))
        val first = source.symbols.all.first { source.reference(it) == "U1" }
        val problems = mutableListOf<String>()
        val pins = units.unitPins(first, problems).orEmpty().associate { it.unit to it.pins.toMap() }
        assertEquals(
            mapOf(
                1 to mapOf("1" to "OUT", "2" to "-IN", "3" to "+IN"),
                2 to mapOf("5" to "+IN", "6" to "-IN", "7" to "OUT"),
                3 to mapOf("4" to "VEE", "8" to "VCC"),
            ),
            pins,
        )
        assertEquals("mode=repeat shared=VCC,VEE", units.decomposition(first).toString())
        assertEquals(emptyList(), problems)
    }

    @Test
    fun isTheSameEachTime() {
        for (name in listOf("opamp", "npn_ce_amp", "parallel_caps")) {
            val design = simulated("spice_netlists/$name/$name")
            assertEquals(design.circuit().lines(), design.circuit().lines())
        }
    }

    @Test
    fun savesWhatIsAskedFor() {
        val circuit = simulated("spice_netlists/potentiometers/potentiometers").circuit()
        val all = SpiceRequests(savesVoltages = true, savesCurrents = true, savesPowers = true)
        val asked = lines(circuit.toSpice(all)).filter { it.startsWith(".save") || it.startsWith(".probe") || it == ".op" }
        assertEquals(listOf(".save all", ".probe alli", ".probe p(V1)"), asked)
    }

    @Test
    fun groundIsGroundOnEverySheet() {
        for (scope in PowerScope.entries) {
            for (name in listOf("0", "GND", "gNd")) {
                val design = simulated("ERC_dynamic_power_symbol_test")
                val (path, file) = design.schematic.files.entries.first { (_, file) ->
                    file.items.items.any { it is Symbol && isReference(it) && file.librarySymbol(it)?.isPower == true }
                }
                val symbols = file.symbols.mapValues { (_, it) -> if (it.isPower) it.copy(power = scope) else it }
                val changed = design.schematic.withFile(path, file.copy(symbols = symbols))
                val named = Simulated(changed, design.files).edited {
                    if (it !is Symbol || !isReference(it)) return@edited it
                    it.copy(fields = it.fields.map { field -> if (field.kind == FieldKind.VALUE) field.withText(name) else field })
                }
                val nets = named.circuit().nets
                assertContains(nets, name, "$scope")
                assertTrue(nets.none { it.endsWith("/$name") }, "$scope $name")
            }
        }
    }

    private fun isReference(it: Symbol) = it.field(FieldKind.VALUE)?.text.orEmpty().startsWith("REF")

    @Test
    fun canBeOfOneSheetAndThoseBelowIt() {
        val name = "First Subsheet"
        for (isExcluded in listOf(false, true)) {
            val own = Attributes(isExcludedFromSimulation = isExcluded)
            val other = Attributes(isExcludedFromSimulation = !isExcluded)
            val design = simulated("netlists/hierarchy_aliases/hierarchy_aliases").edited { item ->
                if (item !is Sheet || item.name != name) return@edited item
                val instances = item.instances.map { it.copy(variants = mapOf("other" to Variant(attributes = other))) }
                item.copy(attributes = own, instances = instances)
            }
            val top = design.schematic.hierarchy.places.single { it.name == name && it.parent?.parent == null }
            val within = design.source().symbols.all.filter { it.place.isWithin(top) }.map { design.source().reference(it) }
            fun found(variant: String) = design.source(variant).circuit(design.files, top).items.map { it.reference }.toSet()
            val all = within.filter { !it.startsWith("#") }.toSet()
            assertTrue(all.isNotEmpty())
            assertEquals(if (isExcluded) emptySet() else all, found(""))
            assertEquals(if (isExcluded) all else emptySet(), found("other"))
        }
    }

    @Test
    fun hasTheHierarchicalLabelsAsPorts() {
        val circuit = simulated(
            "hierarchy_driver_ranking/hierarchy_driver_ranking",
        ).let { it.source().circuit(it.files, hasPorts = true) }
        val text = circuit.toSubcircuit("amp")
        assertTrue(text.startsWith("*\n\n.subckt amp\n+       "), text)
        assertTrue(text.endsWith("\n.ends\n"))
        assertEquals(listOf("N2", "N1", "N3", "N4"), circuit.ports.map { it.name })
    }

    @Test
    fun writesNetsAsTheFieldSays() {
        val pattern = "%vd[? ?]"
        val design = simulated("spice_netlists/rlc/rlc").edited { item ->
            if (item is Symbol &&
                item.instances.any { it.reference == "Rp1" }
            ) {
                item.copy(fields = item.fields + field("Sim.NodesFormat", pattern))
            } else {
                item
            }
        }
        assertEquals("Rp1 %vd[ /Vp   GND ] 1k\n", design.circuit().item("Rp1")?.itemLines())
        val wrong = design.edited { item ->
            if (item !is Symbol) return@edited item
            item.copy(fields = item.fields.map { if (it.name == "Sim.NodesFormat") it.withText("?") else it })
        }.circuit()
        assertEquals(null, wrong.item("Rp1"))
        assertEquals(
            listOf("Error in parsing model 'Rp1': Sim.NodesFormat does not have one '?' for each of 2 pins"),
            wrong.problems,
        )
    }
}
