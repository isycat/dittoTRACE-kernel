package dittotrace.project

import dittotrace.files.Json
import dittotrace.schematic.files.checkSettings
import dittotrace.testkit.kicadText
import kotlin.test.Test
import kotlin.test.assertEquals

class SettingsOfKicad10Test {
    private fun settings(text: String) = Json.parse(text) as Json.Object

    @Test
    fun settingsOfKicadsOwnProjectLoseNothing() {
        val current = settings(kicadText("qa/data/downgrade/golden/current/body_styles.kicad_pro"))
        val older = SettingsOfKicad10(current)
        val written = older.settings(checkSettings(current).exclusions)
        assertEquals(emptySet(), older.lost)
        val golden = settings(kicadText("qa/data/downgrade/golden/v10/body_styles.kicad_pro"))
        for (path in listOf("erc.meta", "erc.erc_exclusions", "board.design_settings", "tuning_profiles")) {
            assertEquals(golden[path], written[path], path)
        }
    }

    @Test
    fun whatKicad10DoesNotKnowIsTold() {
        val id = "00000000-0000-0000-0000-00000000000a"
        fun fault(type: String) =
            """{"marker":{"error_type":"$type","position":{"x_nm":"5","y_nm":"7"},"items":[{"value":"$id"}]},"comment":"as planned"}"""
        val older = SettingsOfKicad10(
            settings(
                """{"board":{"design_settings":{
                "drc_exclusions":[${fault("DRCET_LINE_WIDTH")},${fault("DRCET_HOLE_ASPECT_RATIO")}],
                "rule_severities":{"line_width":"error"}}},
                "net_settings":{"net_chain_classes":{"a":"b"}}}""",
            ),
        )
        val written = older.settings(emptyList())
        assertEquals(2, older.lost.size, "${older.lost}")
        val nil = "00000000-0000-0000-0000-000000000000"
        assertEquals("[[\"text_thickness|5|7|$id|$nil\",\"as planned\"]]", written.oneLine("board.design_settings.drc_exclusions"))
        assertEquals("error", written.text("board.design_settings.rule_severities.text_thickness"))
        assertEquals(emptyMap(), written.members("net_settings"))
    }

    private fun Json.Object.oneLine(path: String) = list(path).joinToString(",", "[", "]") { fault ->
        (fault as Json.Array).items.joinToString(",", "[", "]") { "\"${(it as Json.Text).value}\"" }
    }
}
