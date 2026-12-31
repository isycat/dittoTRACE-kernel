package dittotrace.schematic.checks

import dittotrace.schematic.Symbol
import dittotrace.simulation.LibraryFile
import dittotrace.simulation.LibraryFiles
import dittotrace.testkit.kicadText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ModelChecksTest {
    private val library = "qa/data/eeschema/spice_netlists/rectifier/diode.lib"
    private val files = LibraryFiles { path, _ -> if (path == library) LibraryFile(path, kicadText(path)) else null }

    private fun Symbol.withModel(name: String, path: String = library): Symbol {
        val model = mapOf("Sim.Device" to "D", "Sim.Library" to path, "Sim.Name" to name, "Sim.Pins" to "1=K 2=A")
        return copy(fields = fields.filter { it.name !in model } + model.map { (field, text) -> field(field, text) })
    }

    @Test
    fun aModelIsMissedOnEachSheetThatAsksForIt() {
        val design = kicadProject("legacy_hierarchy/legacy_hierarchy", models = files)
        val places = design.places("ampli_ht.kicad_sch")
        val symbol = design.items<Symbol>(places[0]).first { it.instance(places[0].path)?.reference.orEmpty().startsWith("D") }
        fun faults(name: String, path: String = library): List<Violation> {
            design.edit(places[0], symbol.id) { (it as Symbol).withModel(name, path) }
            val found = design.find(Check.SIMULATION_MODEL)
            assertEquals(design.findAnew(), found)
            return found.filter { symbol.id in it.items }
        }
        assertEquals(emptyList(), faults("DIODE1"))
        val missing = faults("MISSING_MODEL")
        assertEquals(places.map { it.path }.toSet(), missing.map { it.sheet }.toSet())
        for (fault in missing) {
            assertEquals(listOf(fault.sheet), fault.itemSheets)
            assertEquals(symbol.at, fault.at)
            assertTrue("could not find base model 'MISSING_MODEL'" in fault.text)
        }
        val numbered = "DIODE\${#}"
        assertEquals(places.filter { it.page !in listOf("1", "2") }.map { it.path }.toSet(), faults(numbered).map { it.sheet }.toSet())
        assertEquals(2, faults("DIODE1", "other.lib").size)
    }
}
