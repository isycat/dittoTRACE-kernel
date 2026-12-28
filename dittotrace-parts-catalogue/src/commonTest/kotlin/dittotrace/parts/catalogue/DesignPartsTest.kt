package dittotrace.parts.catalogue

import dittotrace.expressions.Surroundings
import dittotrace.parts.AssemblyHouse
import dittotrace.parts.PartsSource
import dittotrace.parts.catalogue.CataloguePart.Readiness
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.files.loadSchematicProject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DesignPartsTest {
    private object StillWorld : Surroundings {
        override fun now(): Long = 0

        override fun clockOffset(time: Long): Int = 0

        override fun random(): Double = 0.5
    }

    private fun symbol(reference: String, value: String, footprint: String, number: String): String {
        val texts = listOf("Reference" to reference, "Value" to value, "Footprint" to footprint, "LCSC Part #" to number)
        val fields = texts.joinToString("") { (name, text) ->
            "(property \"$name\" \"$text\" (at 0 0 0) (effects (font (size 1.27 1.27))))"
        }
        val id = "00000000-0000-0000-0000-" + reference.hashCode().toUInt().toString().padStart(12, '0')
        return "(symbol (lib_id \"Device:R\") (at 0 0 0) (unit 1) (in_bom yes) (on_board yes) (dnp no) (uuid \"$id\") $fields " +
            "(instances (project \"t\" (path \"/00000000-0000-0000-0000-000000000001\" (reference \"$reference\") (unit 1)))))"
    }

    private val sheet =
        "(kicad_sch (version 20250114) (generator \"test\") (uuid \"00000000-0000-0000-0000-000000000001\") (paper \"A4\") " +
            "(lib_symbols (symbol \"Device:R\")) " +
            symbol("R1", "10k", "Resistor_SMD:R_0603_1608Metric", "C1") + symbol("R2", "10K", "Resistor_SMD:R_0603_1608Metric", "C1") +
            symbol("R3", "4k7", "Resistor_SMD:R_0603_1608Metric", "C1") + symbol("R4", "10k", "Resistor_SMD:R_0402_1005Metric", "C1") +
            symbol("R5", "220", "Resistor_SMD:R_0603_1608Metric", "") + symbol("R6", "1k", "Resistor_SMD:R_0603_1608Metric", "C9") +
            "(sheet_instances (path \"/\" (page \"1\"))))"

    private fun resistor(number: String, value: String, case: String, stock: Int, readiness: Readiness = Readiness.BASIC) = CataloguePart(
        number,
        description = "$value ±1% $case",
        case = case,
        stock = stock,
        prices = listOf(PriceStep(1, 0.01)),
        readiness = readiness,
    )

    private val catalogue = PartCatalogue(
        "LCSC",
        "2026-12-27",
        listOf(
            resistor("C1", "10kΩ", "0603", 30),
            resistor("C2", "10kΩ", "0603", 5000, Readiness.EXTENDED),
            resistor("C3", "10kΩ", "0402", 5000),
            resistor("C4", "220Ω", "0603", 5000),
            resistor("C5", "220kΩ", "0603", 5000),
        ),
    )

    private fun design(boards: Int): DesignParts {
        val project =
            checkNotNull(loadSchematicProject("t.kicad_sch") { path -> sheet.encodeToByteArray().takeIf { path == "t.kicad_sch" } })
        val source = PartsSource(SchematicTexts(PlacedSymbols(project.schematic, ""), StillWorld))
        return DesignParts(source, AssemblyHouse.JLCPCB, catalogue, boards)
    }

    @Test
    fun partsWithOneNumberAreBoughtTogether() {
        val lines = design(5).lines
        assertEquals(listOf("R1", "R2", "R3", "R4"), lines.first().line.references)
        assertEquals(20, lines.first().needed)
        assertEquals(0.2, lines.first().cost)
    }

    @Test
    fun doubtsAreNamed() {
        val doubts = design(10).lines.associate { it.line.references.last() to it.doubts }
        // One number for resistors of two sizes and two values cannot be right.
        assertEquals(listOf(PartDoubt.TOO_FEW, PartDoubt.OTHER_CASE, PartDoubt.OTHER_VALUE), doubts["R4"])
        assertEquals(listOf(PartDoubt.NO_NUMBER), doubts["R5"])
        assertEquals(listOf(PartDoubt.NOT_FOUND), doubts["R6"])
        assertFalse(design(10).isCostWhole)
    }

    @Test
    fun othersHaveTheSameValueAndCase() {
        val design = design(10)
        val open = design.lines.single { it.number.isEmpty() }
        assertEquals(listOf("C4"), design.othersFor(open).map { it.part.number })
    }
}
