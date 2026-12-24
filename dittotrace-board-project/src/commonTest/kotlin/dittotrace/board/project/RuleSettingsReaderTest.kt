package dittotrace.board.project

import dittotrace.board.TeardropStyle
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleSettings
import dittotrace.files.Json
import dittotrace.model.Layer
import dittotrace.model.Severity
import kotlin.test.Test
import kotlin.test.assertEquals

private fun settings(text: String): RuleSettings = ruleSettings(Json.parse(text) as Json.Object)

private fun board(text: String): RuleSettings = settings("""{"board": {"design_settings": {$text}}}""")

class RuleSettingsReaderTest {
    @Test
    fun sizesAreReadInMillimetres() {
        val least = board(""""rules": {"min_clearance": 0.15, "min_silk_clearance": -0.1, "min_resolved_spokes": 1}""").least
        assertEquals(150_000, least.clearance)
        assertEquals(-100_000, least.silkClearance)
        assertEquals(1, least.spokes)
    }

    @Test
    fun sizesOutOfRangeAreLeftAsUsual() {
        val least = board(""""rules": {"min_clearance": 26, "min_track_width": -1, "min_hole_to_hole": "0.3"}""").least
        assertEquals(RuleSettings().least, least)
    }

    @Test
    fun namesOfOlderFilesStillCount() {
        assertEquals(120_000, board(""""rules": {"min_text_thickness": 0.12}""").least.silkLineWidth)
        val both = board(""""rules": {"min_text_thickness": 0.12, "min_silk_line_width": 0.2}""")
        assertEquals(200_000, both.least.silkLineWidth)
        val old = board(""""rule_severities": {"hole_near_hole": "error", "text_thickness": "ignore"}""")
        assertEquals(Severity.ERROR, old.severity(BoardCheck.HOLE_TO_HOLE))
        assertEquals(Severity.IGNORED, old.severity(BoardCheck.LINE_WIDTH))
        val renamed = board(""""rule_severities": {"hole_near_hole": "error", "hole_to_hole": "ignore"}""")
        assertEquals(Severity.IGNORED, renamed.severity(BoardCheck.HOLE_TO_HOLE))
    }

    @Test
    fun oldSwitchesForCourtyardsBecomeSeverities() {
        val settings = board(""""rule_severities": {"legacy_no_courtyard_defined": true, "legacy_courtyards_overlap": false}""")
        assertEquals(Severity.ERROR, settings.severity(BoardCheck.MISSING_COURTYARD))
        assertEquals(Severity.IGNORED, settings.severity(BoardCheck.COURTYARDS_OVERLAP))
    }

    @Test
    fun theStyleOfTeardropsBetweenTracksIsRead() {
        val old = """"teardrop_options": [{"td_maxlen": 0.8, "td_curve_segcount": 5}]"""
        val entry = """{"td_target_name": "td_track_end", "td_enabled": true, "td_maxheight": 1.5, "td_length_ratio": 0.4}"""
        val style = board(
            """$old, "teardrop_parameters": [{"td_target_name": "td_round_shape", "td_maxlen": 3.0}, $entry]""",
        ).trackTeardrops
        assertEquals(TeardropStyle(isOn = true, longest = 800_000, widest = 1_500_000, lengthRatio = 0.4, isCurved = true), style)
        assertEquals(false, board(old).trackTeardrops.isOn)
    }

    @Test
    fun tuningProfilesAreRead() {
        val profile = settings(
            """{"tuning_profiles": {"tuning_profiles_impedance_geometric": [{"profile_name": "USB", "type": 1, "layer_entries": [
                {"signal_layer": "In1.Cu", "top_reference_layer": "F.Cu", "bottom_reference_layer": "In2.Cu",
                 "width": 105918, "diff_pair_gap": 152400, "delay": 6883000}]}]}}""",
        ).tuningProfiles.single()
        assertEquals("USB", profile.name)
        assertEquals(true, profile.isPair)
        val layer = profile.layers.single()
        assertEquals(Layer.ofFileName("In1.Cu"), layer.layer)
        assertEquals(105_918, layer.width)
        assertEquals(152_400, layer.pairGap)
    }
}
