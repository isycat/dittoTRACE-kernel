package dittotrace.netlist.files

import dittotrace.model.LibraryId
import dittotrace.netlist.NetlistUse
import dittotrace.netlist.netlist
import dittotrace.syntax.SyntaxError
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class KicadNetlistReaderTest {
    @Test
    fun whatIsWrittenIsReadBack() {
        for (name in listOf("nested_groups", "stacked_pin_nomenclature", "net_chains_four_nets")) {
            val netlist = kicadSchematic(name).source().netlist(NetlistUse.BOARD)
            val written = netlist.toKicad(ORIGIN)
            assertContentEquals(written, readKicadNetlist(written).toKicad(ORIGIN), name)
        }
    }

    @Test
    fun groupsKeepTheirMembers() {
        val netlist = readKicadNetlist(kicadFile("qa/data/pcbnew/netlists/nested_groups.net"))
        assertEquals(3, netlist.parts.size)
        assertEquals(setOf("OUTER", "INNER"), netlist.groups.map { it.name }.toSet())
        assertTrue(netlist.groups.single { it.name == "INNER" }.id in netlist.groups.single { it.name == "OUTER" }.members)
    }

    @Test
    fun variantsSayWhatDiffers() {
        val part = readKicadNetlist(
            """
            (export (version "E") (components (comp (ref "C1") (value "10uF") (footprint "Capacitor_SMD:C_0805")
              (libsource (lib "Device") (part "C") (description "")) (property (name "dnp"))
              (variants (variant (name "High") (property (name "dnp") (value "0")) (property (name "exclude_from_bom") (value "1"))
                (fields (field (name "Value") "22uF")))))))
            """.trimIndent().encodeToByteArray(),
        ).parts.single()
        assertEquals(LibraryId("Device", "C"), part.source)
        assertTrue(part.attributes.isNotFitted)
        val variant = part.variants.single()
        assertEquals("High", variant.name)
        assertEquals(part.attributes.copy(isNotFitted = false, isExcludedFromParts = true), variant.attributes)
        assertEquals("22uF", variant.fields.single().text)
    }

    @Test
    fun aFileThatStopsIsRefused() {
        assertFailsWith<SyntaxError> { readKicadNetlist("(export (components".encodeToByteArray()) }
        assertFailsWith<SyntaxError> { readKicadNetlist("PADS".encodeToByteArray()) }
    }
}
