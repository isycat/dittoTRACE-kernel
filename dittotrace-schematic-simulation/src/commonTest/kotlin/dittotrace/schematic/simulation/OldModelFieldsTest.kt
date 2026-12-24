package dittotrace.schematic.simulation

import dittotrace.schematic.FieldKind
import dittotrace.schematic.Symbol
import dittotrace.schematic.named
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OldModelFieldsTest {
    /** What becomes of the [old] fields of a part, and its value under the name `Value`. */
    private fun updated(reference: String, value: String?, vararg old: Pair<String, String>): Map<String, String> {
        val design = simulated("spice_netlists/rectifier/rectifier").edited { item ->
            if (item !is Symbol || item.instances.none { it.reference == reference }) return@edited item
            val fixed = item.fields.filter { it.kind != FieldKind.USER }
                .map { if (it.kind == FieldKind.VALUE && value != null) it.withText(value) else it }
            item.copy(fields = fixed + old.map { (name, text) -> field(name, text) })
        }
        val schematic = design.schematic.withCurrentModelFields(design.files)
        val symbol = schematic.files.values.flatMap { it.items.items }.filterIsInstance<Symbol>()
            .single { it.instances.any { instance -> instance.reference == reference } }
        assertSame(schematic, schematic.withCurrentModelFields(design.files))
        return symbol.fields.filter { it.kind == FieldKind.USER || it.kind == FieldKind.VALUE }.associate { it.name to it.text }
    }

    @Test
    fun findsTheModelInTheLibrary() {
        assertEquals(
            mapOf(
                "Value" to "\${SIM.NAME}",
                "Sim.Library" to "diode.lib",
                "Sim.Name" to "DIODE1",
                "Sim.Params" to "area=2",
                "Sim.Pins" to "2=1 1=2",
            ),
            updated("D1", "DIODE1 area=2", "Spice_Primitive" to "D", "Spice_Lib_File" to "diode.lib", "Spice_Node_Sequence" to "{2, 1}"),
        )
    }

    @Test
    fun keepsWhatItDoesNotKnowAsCode() {
        assertEquals(
            mapOf(
                "Value" to "\${SIM.PARAMS}",
                "Sim.Device" to "SPICE",
                "Sim.Params" to "type=\"D\" model=\"OTHER\" lib=\"diode.lib\"",
                "Sim.Pins" to "1=1 2=2",
            ),
            updated("D1", "OTHER", "Spice_Primitive" to "D", "Spice_Lib_File" to "diode.lib"),
        )
    }

    @Test
    fun readsSources() {
        assertEquals(
            mapOf("Value" to "5", "Sim.Device" to "V", "Sim.Type" to "DC", "Sim.Pins" to "1=+ 2=-"),
            updated("V1", "x", "Spice_Primitive" to "V", "Spice_Model" to "dc 5"),
        )
        assertEquals(
            mapOf(
                "Value" to "x",
                "Sim.Device" to "V",
                "Sim.Type" to "SIN",
                "Sim.Params" to "dc=0 ampl=1M f=1k",
                "Sim.Pins" to "1=+ 2=-",
            ),
            updated("V1", "x", "Spice_Primitive" to "V", "Spice_Model" to "sin(0 1Meg 1k)"),
        )
    }

    @Test
    fun leavesPlainValuesAlone() {
        assertEquals(
            mapOf("Value" to "10MEG", "Sim.Pins" to "1=1 2=2"),
            updated(
                "R1",
                "10MEG",
                "Spice_Primitive" to "R",
                "Spice_Node_Sequence" to "1 2",
            ),
        )
    }

    @Test
    fun renamesFieldsWithAnUnderscore() {
        val passive = updated("R1", null, "Sim_Device" to "R", "Sim_Pins" to "2 1")
        assertEquals("1=- 2=+", passive["Sim.Pins"])
        assertEquals("R", passive["Sim.Device"])
        assertEquals("1=2 2=1", updated("D1", null, "Sim_Pins" to "2 1", "Sim_Type" to "X")["Sim.Pins"])
    }

    @Test
    fun mendsFieldsOfTheFirstVersions() {
        val pot = updated("R1", null, "Sim.Device" to "R", "Sim.Type" to "POT", "Sim.Pins" to "1=+ 2=- 3=wiper")
        assertEquals("1=r1 2=r0 3=wiper", pot["Sim.Pins"])
        val noise = updated("V1", null, "Sim.Device" to "V", "Sim.Type" to "RANDNORMAL", "Sim.Params" to "min=0 max=0 dt=1m stddev=2")
        assertEquals("RANDGAUSSIAN", noise["Sim.Type"])
        assertEquals("ts=1m stddev=2", noise["Sim.Params"])
        val coupling = updated("R1", null, "Sim.Device" to "L", "Sim.Type" to "MUTUAL")
        assertEquals("K", coupling["Sim.Device"])
        assertEquals(null, coupling["Sim.Type"])
    }

    @Test
    fun givesNewFieldsTheLooksOfOldOnes() {
        val design = simulated("spice_netlists/rectifier/rectifier").edited { item ->
            if (item !is Symbol || item.instances.none { it.reference == "D1" }) return@edited item
            val value = item.field(FieldKind.VALUE)?.withText("DIODE1 area=2")
            item.copy(fields = listOfNotNull(value, field("Spice_Lib_File", "diode.lib")))
        }.let { it.schematic.withCurrentModelFields(it.files) }
        val diode = design.files.values.flatMap { it.items.items }.filterIsInstance<Symbol>()
            .single { it.instances.any { instance -> instance.reference == "D1" } }
        val value = checkNotNull(diode.field(FieldKind.VALUE))
        val name = checkNotNull(diode.fields.named("Sim.Name"))
        val parameters = checkNotNull(diode.fields.named("Sim.Params"))
        assertEquals(value.at to value.content.format, name.at to name.content.format)
        assertEquals(value.at.y, parameters.at.y)
        assertTrue(parameters.at.x > name.at.x)
    }
}
