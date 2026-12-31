package dittotrace.netlist.files

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** The netlists for boards of other programs, as KiCad writes them. */
class BoardNetlistsTest {
    private val source = kicadSchematic("netlists/issue16439/issue16439").source()

    @Test
    fun pads() {
        val points = listOf(5, 6, 2, 3, 8, 4, 1, 7).joinToString("") { "TP$it              TestPoint\n" }
        val nets = listOf("A0" to 1, "A1" to 2, "B0" to 3, "B1" to 4).joinToString("") { (name, at) ->
            "*SIGNAL* /demo_bus.$name\nTP$at.1 TP${at + 4}.1 \n"
        }
        assertEquals("*PADS-PCB*\n*PART*\n$points\n*NET*\n$nets*END*\n", source.toPads())
    }

    @Test
    fun cadstar() {
        val text = source.toCadstar(ORIGIN)
        assertContains(
            text,
            ".HEA\n.TIM 2026-12-24T12:00:00\n.APP \"test\"\n.TYP FULL\n\n.ADD_COM     TP5     \"TestPoint\"     \"\$noname\"\n",
        )
        assertContains(text, "\"\$noname\"\n\n\n.ADD_TER   TP1   1     \"/demo_bus.A0\"\n.TER       TP5   1\n\n.ADD_TER ")
        assertContains(text, ".TER       TP8   1\n\n.END\n")
    }

    @Test
    fun orcad() {
        val text = source.toOrcad(ORIGIN)
        val first = " ( /14c4399a-ebdd-4981-90af-83d7f164e8a6 \$noname  TP5 TestPoint\n  (    1 /demo_bus.A0 )\n )\n"
        assertContains(text, "( { EESchema Netlist Version 1.1 created  2026-12-24T12:00:00 }\n$first ( ")
        assertContains(text, "  (    1 /demo_bus.B0 )\n )\n)\n*\n")
    }

    @Test
    fun allegro() {
        val written = kicadSchematic("netlists/hierarchy_aliases/hierarchy_aliases").source().toAllegro(ORIGIN)
        val expected = """
            (NETLIST)
            (Source: test.kicad_sch)
            (Date: 2026-12-24T12:00:00)
            ${'$'}PACKAGES
            ! 'r' ! 'R' ; R1, R2, R3, R4
            ${'$'}A_PROPERTIES
            'ROOM' 'First_Subsheet-Sub2' ; R1, R2
            'ROOM' 'Second_Subsheet-Sub2' ; R3, R4
            ${'$'}NETS
            '/S0.BOOT.SCL'; R2.2
            '/S0.BOOT.SDA'; R1.2
            '/S1.BOOT.SCL'; R4.2
            '/S1.BOOT.SDA'; R3.2
            GND; R1.1, R2.1, R3.1, R4.1
            ${'$'}END

        """.trimIndent().replace(", ", ",\n\t")
        assertEquals(expected, written.netlist)
        val device = """
            PACKAGE 'r'
            CLASS IC
            PINCOUNT 2
            PINORDER MAIN , __1, __2
            FUNCTION MAIN MAIN , 1, 2
            PACKAGEPROP VALUE R
            END

        """.trimIndent().replace(" , ", " ,\n\t").replace(", ", ",\n\t")
        assertEquals(mapOf("r" to device), written.devices)
        assertEquals(emptyList(), written.warnings)
    }
}
