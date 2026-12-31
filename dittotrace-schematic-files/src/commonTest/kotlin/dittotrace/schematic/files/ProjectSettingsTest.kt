package dittotrace.schematic.files

import dittotrace.files.Json
import dittotrace.files.format
import dittotrace.nets.NetClass
import dittotrace.schematic.BusAlias
import dittotrace.schematic.DrawingStyle
import dittotrace.schematic.Numbering
import dittotrace.schematic.PageReferences
import dittotrace.schematic.UsedReferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ProjectSettingsTest {
    private val path = "amp.kicad_pro"
    private val file = Json.parse(
        """{"board": {"rules": 1}, "schematic": {"drawing": {"field_names": [{"name": "MPN", "url": true, "visible": true}]}}}""",
    ) as Json.Object

    @Test
    fun whatIsWrittenIntoTheSettingsIsReadBack() {
        val before = schematicProject(path, file).settings
        assertSame(file, file.withSchematicSettings(path, before))
        val changed = before.copy(
            variables = mapOf("REV" to "B"),
            fieldNames = listOf("MPN", "Supplier"),
            unitSeparator = ".",
            firstUnit = '1',
            variants = mapOf("Small" to "Tiny parts", "Large" to ""),
            usesReferenceSuffixes = true,
            numbering = Numbering(
                Numbering.Order.BY_Y,
                Numbering.Start.SHEET_X_100,
                5,
                reuses = false,
                used = UsedReferences.NONE + listOf("R1", "R2", "U7"),
            ),
            pageReferences = PageReferences("<", ">", hasOwnPage = false, isShort = true),
            netClasses = before.netClasses.copy(classes = mapOf("Power" to NetClass("Power", trackWidth = 1_000_000)))
                .withPattern("GND", "Power"),
            style = DrawingStyle(2540, 0.2, 0.5, 5080, 9.0, 4.0, marksNotFitted = false, dash = 10.0, gap = 4.5),
            busAliases = listOf(BusAlias("SPI", listOf("SCK", "MISO"))),
        )
        val written = file.withSchematicSettings(path, changed)
        val read = schematicProject(path, Json.parse(written.format()) as Json.Object).settings
        assertEquals(changed.copy(netClasses = read.netClasses), read)
        assertEquals(changed.netClasses.patterns, read.netClasses.patterns)
        assertEquals(1_000_000, read.netClasses.classes.getValue("Power").trackWidth)
        assertEquals(file["board"], written["board"])
        assertEquals(file.list("schematic.drawing.field_names")[0], written.list("schematic.drawing.field_names")[0])
    }
}
