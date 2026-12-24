package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.Footprint.Attribute
import dittotrace.board.FootprintField
import dittotrace.board.FootprintVariant
import dittotrace.board.files.readBoard
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What KiCad's tests check of the variants of a board. */
class VariantsTest {
    private val footprint = readBoard(
        """
        (kicad_pcb (version 20261217) (layers (0 "F.Cu" signal) (2 "B.Cu" signal)) (footprint "T:R" (layer "F.Cu") (at 0 0)
          (property "Reference" "R1" (at 0 0 0) (layer "F.SilkS")) (property "Value" "10K" (at 0 0 0) (layer "F.Fab"))))
        """.trimIndent().encodeToByteArray(),
    ).value.all<Footprint>().single()

    private fun with(vararg attributes: Attribute, variants: Map<String, FootprintVariant> = emptyMap()) =
        footprint.copy(attributes = attributes.toSet(), variants = variants)

    @Test
    fun aVariantTakesTheWordOfTheFootprintWhereItSaysNothing() {
        val flags = mapOf<Attribute, (Boolean) -> FootprintVariant>(
            Attribute.NOT_FITTED to { FootprintVariant(isNotFitted = it) },
            Attribute.NOT_IN_BOM to { FootprintVariant(isNotInBom = it) },
            Attribute.NOT_IN_SIMULATION to { FootprintVariant(isNotInSimulation = it) },
            Attribute.NOT_IN_POSITION_FILES to { FootprintVariant(isNotInPositionFiles = it) },
        )
        for ((attribute, saying) in flags) {
            for (name in listOf("", "Production", "Unknown")) {
                assertFalse(attribute in with().inVariant(name))
                assertTrue(attribute in with(attribute).inVariant(name))
            }
            val not = with(attribute, variants = mapOf("Production" to saying(false)))
            assertTrue(attribute in not.inVariant(""))
            assertTrue(attribute in not.inVariant("Debug"))
            val only = with(variants = mapOf("Production" to saying(true)))
            for (name in listOf("Production", "production", "PrOdUcTiOn")) {
                assertFalse(attribute in not.inVariant(name))
                assertEquals(setOf(attribute), only.inVariant(name).attributes)
            }
        }
    }

    @Test
    fun variantsAreApartFromEachOther() {
        val special = "10kΩ ±5% \"\\ é"
        val both = with(
            variants = mapOf(
                "One" to FootprintVariant(isNotFitted = true, fields = mapOf("Value" to "22K")),
                "Two" to FootprintVariant(fields = mapOf("Value" to special)),
                "All" to FootprintVariant(true, true, true, true),
            ),
        )
        assertEquals(listOf("10K", "22K", special, "10K"), listOf("", "One", "Two", "All").map { both.inVariant(it).value })
        assertEquals(listOf(0, 1, 0, 4), listOf("", "One", "Two", "All").map { both.inVariant(it).attributes.size })
    }

    @Test
    fun variantsAreRenamedAndRemovedWithWhatFootprintsSay() {
        val variant = FootprintVariant(isNotFitted = true)
        val board = Board().edited { add(with(variants = mapOf("OldName" to variant, "Other" to variant))) }
            .withVariant("OldName", "Test description").withVariant("Other")
        assertEquals("OldName", board.variantName("oldname"))
        assertEquals(2, board.withVariant("OTHER", "Same").variants.size)

        val renamed = assertNotNull(board.withRenamedVariant("OldName", "NewName"))
        assertEquals("Test description", renamed.variants["NewName"])
        assertNull(renamed.variantName("OldName"))
        assertEquals(mapOf("NewName" to variant, "Other" to variant), renamed.all<Footprint>().single().variants)
        assertNull(board.withRenamedVariant("OldName", "other"))
        assertNull(board.withRenamedVariant("Missing", "NewName"))

        val removed = board.withoutVariant("oldname")
        assertEquals(setOf("Other"), removed.variants.keys)
        assertEquals(setOf("Other"), removed.all<Footprint>().single().variants.keys)
    }

    @Test
    fun aProjectHasItsVariants() {
        val board = readBoard(kicadFile("qa/data/pcbnew/variant_test/variant_test.kicad_pcb")).value
        val name = assertNotNull(board.variantName("Variant A"))
        val footprints = board.all<Footprint>()
        for (footprint in footprints) for (own in footprint.variants.keys) assertNotNull(board.variantName(own))
        assertEquals("test", footprints.single { it.reference == "R1" }.inVariant(name).field(FootprintField.DATASHEET)?.value)

        // R2 has a footprint of its own in the variant: only one of the two is fitted at a time.
        val (base, other) = footprints.filter { it.reference == "R2" }.partition { "C_3640" in it.source.name }.toList().map { it.single() }
        assertEquals(listOf(false, true), listOf(base, base.inVariant(name)).map { Attribute.NOT_FITTED in it })
        assertEquals(listOf(true, false), listOf(other, other.inVariant(name)).map { Attribute.NOT_FITTED in it })
        assertFalse(Attribute.NOT_IN_BOM in other.inVariant(name))
        assertFalse(Attribute.NOT_IN_POSITION_FILES in other.inVariant(name))
        assertTrue(Attribute.NOT_FITTED in footprints.single { it.reference == "R3" }.inVariant(name))
    }
}
