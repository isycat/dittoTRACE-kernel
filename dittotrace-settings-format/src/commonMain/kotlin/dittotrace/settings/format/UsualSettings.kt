package dittotrace.settings.format

import dittotrace.files.Json

/** The parts of a project file that have a version of their own, by path, with the newest one there is. */
internal val BOARD_VERSIONS = mapOf("board.design_settings" to 4, "tuning_profiles" to 2)
internal val SHARED_VERSIONS = mapOf(
    "net_settings" to 5,
    "component_class_settings" to 0,
    "erc" to 1,
    "schematic" to 1,
    "schematic.ngspice" to 0,
)

private const val VERSION = ".meta.version"

/** This without the numbers of versions that are the newest, or that say nothing as [versions] does not have the part. */
internal fun Json.Object.withoutVersions(versions: Map<String, Int>): Json.Object = versions.entries.fold(this) { json, (part, version) ->
    if (json.whole(part + VERSION) ==
        version
    ) {
        json.without(part + VERSION)
    } else {
        json
    }
}

/** This with the number of the newest version in each part that is there without one. */
internal fun Json.Object.withVersions(versions: Map<String, Int>): Json.Object = versions.entries.fold(this) { json, (part, version) ->
    if (json[part] == null || json[part + VERSION] != null) json else json.with(part + VERSION, Json.of(version))
}

/**
 * What KiCad takes for what a project file does not say about a board. Whether new texts stay upright isn't here: KiCad writes that it is
 * so, but takes no for an answer that isn't there.
 */
internal val USUAL_OF_BOARD = Json.parse(
    """
    {
      "board": {
        "design_settings": {
          "defaults": {
            "apply_defaults_to_fp_barcodes": false, "apply_defaults_to_fp_dimensions": false, "apply_defaults_to_fp_fields": false,
            "apply_defaults_to_fp_shapes": false, "apply_defaults_to_fp_text": false,
            "board_outline_line_width": 0.05, "courtyard_line_width": 0.05,
            "copper_line_width": 0.2, "copper_text_italic": false, "copper_text_size_h": 1.5, "copper_text_size_v": 1.5,
            "copper_text_thickness": 0.3,
            "fab_line_width": 0.1, "fab_text_italic": false, "fab_text_size_h": 1.0, "fab_text_size_v": 1.0,
            "fab_text_thickness": 0.15,
            "other_line_width": 0.1, "other_text_italic": false, "other_text_size_h": 1.0, "other_text_size_v": 1.0,
            "other_text_thickness": 0.15,
            "silk_line_width": 0.1, "silk_text_italic": false, "silk_text_size_h": 1.0, "silk_text_size_v": 1.0,
            "silk_text_thickness": 0.1,
            "dimension_precision": 4, "dimension_units": 3,
            "dimensions": {
              "arrow_length": 1270000, "extension_offset": 500000, "keep_text_aligned": true, "suppress_zeroes": true,
              "text_position": 0, "units_format": 0
            }
          },
          "teardrop_options": [
            {
              "td_onvia": true, "td_onpthpad": true, "td_onsmdpad": true, "td_ontrackend": false, "td_onroundshapesonly": false
            }
          ],
          "tuning_pattern_settings": {
            "single_track_defaults": {
              "min_amplitude": 0.2, "max_amplitude": 1.0, "spacing": 0.6, "corner_style": 1, "corner_radius_percentage": 80,
              "single_sided": false
            },
            "diff_pair_defaults": {
              "min_amplitude": 0.2, "max_amplitude": 1.0, "spacing": 1.0, "corner_style": 1, "corner_radius_percentage": 80,
              "single_sided": false
            },
            "diff_pair_skew_defaults": {
              "min_amplitude": 0.2, "max_amplitude": 1.0, "spacing": 0.6, "corner_style": 1, "corner_radius_percentage": 80,
              "single_sided": false
            }
          },
          "zones_allow_external_fillets": false
        },
        "idf_export": {
          "calculate_height_from_models": true, "include_dnp": true, "include_unspecified": true, "origin_mode": 2,
          "part_number_field": "Value", "units": 0, "user_origin_x": 0.0, "user_origin_y": 0.0
        },
        "ipc2581": {
          "bom_rev": "", "custom_sections": false, "dist": "", "distpn": "", "internal_id": "", "mfg": "", "mode": "", "mpn": "",
          "net_names": "", "ref_des": "", "sch_revision": "", "sections": ""
        }
      },
      "pcbnew": {
        "last_paths": {
          "gencad": "", "idf": "", "netlist": "", "plot": "", "pos_files": "", "specctra_dsn": "", "step": "", "svg": "", "vmrl": "", "vrml": ""
        },
        "page_layout_descr_file": ""
      }
    }
    """,
) as Json.Object

/** The same for what all of a project shares. */
internal val USUAL_OF_PROJECT = Json.parse(
    """
    {
      "schematic": {
        "annotation": { "increment_pasted_suffix": true },
        "bom_export_filename": "${'$'}{PROJECTNAME}.csv",
        "drawing": {
          "default_text_size": 50.0, "intersheets_ref_show": false, "operating_point_overlay_i_precision": 3,
          "operating_point_overlay_i_range": "~A", "operating_point_overlay_v_precision": 3, "operating_point_overlay_v_range": "~V",
          "overbar_offset_ratio": 1.23
        },
        "legacy_lib_dir": "",
        "ngspice": { "fix_include_paths": true, "model_mode": 4, "workbook_filename": "" },
        "page_layout_descr_file": "",
        "plot_directory": ""
      },
      "workspace": { "backend": "", "binding": "", "workspace_id": "" }
    }
    """,
) as Json.Object
