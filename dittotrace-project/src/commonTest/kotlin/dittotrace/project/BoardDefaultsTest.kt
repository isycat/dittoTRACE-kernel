package dittotrace.project

import dittotrace.files.Json
import dittotrace.files.KicadFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DEFAULTS = "board.design_settings.defaults"

/** All that KiCad 10 has under `defaults`, none of it as KiCad has it from the start. */
private const val CHANGED = """{
  "apply_defaults_to_fp_barcodes": true, "apply_defaults_to_fp_dimensions": true, "apply_defaults_to_fp_fields": true,
  "apply_defaults_to_fp_shapes": true, "apply_defaults_to_fp_text": true,
  "board_outline_line_width": 0.06, "courtyard_line_width": 0.07,
  "copper_line_width": 0.21, "copper_text_italic": true, "copper_text_size_h": 1.6, "copper_text_size_v": 1.7,
  "copper_text_thickness": 0.31, "copper_text_upright": false,
  "fab_line_width": 0.11, "fab_text_italic": true, "fab_text_size_h": 1.1, "fab_text_size_v": 1.2,
  "fab_text_thickness": 0.16, "fab_text_upright": false,
  "other_line_width": 0.12, "other_text_italic": true, "other_text_size_h": 1.3, "other_text_size_v": 1.4,
  "other_text_thickness": 0.17, "other_text_upright": false,
  "silk_line_width": 0.13, "silk_text_italic": true, "silk_text_size_h": 0.8, "silk_text_size_v": 0.9,
  "silk_text_thickness": 0.14, "silk_text_upright": false,
  "dimension_precision": 2, "dimension_units": 1,
  "dimensions": {
    "arrow_length": 1280000, "extension_offset": 510000, "keep_text_aligned": false, "suppress_zeroes": false,
    "text_position": 1, "units_format": 2
  },
  "pads": {"drill": 0.9, "height": 1.3, "width": 2.6},
  "zones": {
    "border_display_style": 3, "border_hatch_pitch": 0.6, "corner_radius": 0.4, "corner_smoothing": 2, "fill_mode": 1,
    "hatch_gap": 1.6, "hatch_orientation": 45.0, "hatch_smoothing_level": 2, "hatch_smoothing_value": 0.3, "hatch_thickness": 1.1,
    "min_clearance": 0.41, "min_island_area": 12.5, "min_thickness": 0.26, "pad_connection": 3, "remove_islands": 2,
    "thermal_relief_gap": 0.42, "thermal_relief_spoke_width": 0.43
  }
}"""

/** Holds what a board has for new things to what the project of KiCad said. */
class BoardDefaultsTest {
    private val zones = "$DEFAULTS.zones"

    private fun imported(defaults: String): Project {
        val settings = SETTINGS.replace("\"rules\": {", "\"meta\": {\"version\": 2}, \"defaults\": $defaults, \"rules\": {")
        val files = directory("amp.kicad_pro" to settings, "amp.kicad_sch" to SCHEMATIC, "amp.kicad_pcb" to EMPTY_BOARD)
        return importKicadProject(files, "amp.kicad_pro").project
    }

    private fun Project.settings() = boardSettings(head.boards.first())

    private fun Project.exported(format: KicadFormat) =
        Json.parse(toKicad(format).files.getValue("amp.kicad_pro").decodeToString()) as Json.Object

    @Test
    fun allDefaultsOfKicadAreKept() {
        val expected = Json.parse(CHANGED)
        val project = imported(CHANGED)
        val saved = Project.read(project.toFile())
        val changed = saved.withBoardSettings(
            saved.head.boards.first(),
            saved.settings().with("$DEFAULTS.silk_line_width", Json.Number("0.2")),
        )
        assertEquals(expected, project.settings()[DEFAULTS])
        assertEquals(expected, saved.settings()[DEFAULTS])
        assertEquals(expected, openProject(MemoryDirectory(project.toDirectory())).project.settings()[DEFAULTS])
        for (format in listOf(KicadFormat.KICAD_10, KicadFormat.KICAD_11)) {
            assertEquals(expected, saved.exported(format)[DEFAULTS], "$format")
            val said = changed.exported(format).with("$DEFAULTS.silk_line_width", Json.Number("0.13"))
            assertEquals(expected, said[DEFAULTS], "$format")
        }
    }

    @Test
    fun oldNamesOfNewCopperAreasAreTakenOnce() {
        val old = """"thermal_gap": 0.3, "thermal_width": 0.35, "pads": "SOLID", "islands": "KEEP""""
        val taken = imported("{\"zones\": {$old, \"min_clearance\": 0.4}}")
        for (settings in listOf(taken.settings(), Project.read(taken.toFile()).settings(), taken.exported(KicadFormat.KICAD_10))) {
            val expected = """{"min_clearance": 0.4, "pad_connection": 2, "remove_islands": 1, "thermal_relief_gap": 0.3,
                "thermal_relief_spoke_width": 0.35}"""
            assertEquals(Json.parse(expected), settings[zones])
        }
        val both = imported("{\"zones\": {$old, \"thermal_relief_gap\": 0.6, \"pad_connection\": 0}}").settings()
        assertEquals(0.6, both.number("$zones.thermal_relief_gap"))
        assertEquals(0, both.whole("$zones.pad_connection"))
        assertNull(both["$zones.pads"])
    }

    @Test
    fun oldNamesInAFileOfOursAreTaken() {
        val files = imported("{\"zones\": {\"thermal_relief_gap\": 0.3, \"pad_connection\": 2}}").toDirectory()
        val path = "boards/amp.dittotrace"
        val text = files.getValue(path).decodeToString()
        val older = text.replace("thermal_relief_gap: 0.3", "thermal_gap: 0.3").replace("pad_connection: 2", "pads: SOLID")
        assertTrue("thermal_gap: 0.3" in older && "pads: SOLID" in older)
        val settings = openProject(MemoryDirectory(files + (path to older.encodeToByteArray()))).project.settings()
        assertEquals(Json.parse("""{"pad_connection": 2, "thermal_relief_gap": 0.3}"""), settings[zones])
    }
}
