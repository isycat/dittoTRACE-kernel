package dittotrace.project

import dittotrace.board.project.exclusions
import dittotrace.board.project.toKicad10
import dittotrace.files.Json
import dittotrace.schematic.checks.Exclusion
import dittotrace.schematic.files.toKicad10

private const val DESIGN = "board.design_settings"
private const val PROFILES = "tuning_profiles.tuning_profiles_impedance_geometric"

/** Makes the settings of a project such as KiCad 10 has them. What that does not know goes, and [lost] says so. */
internal class SettingsOfKicad10(private var settings: Json.Object) {
    val lost = LinkedHashSet<String>()

    /** The settings, with the faults of the schematic that are [accepted]. */
    fun settings(accepted: List<Exclusion>): Json.Object {
        faults(accepted)
        board()
        netClasses()
        profiles()
        partLists("schematic")
        VERSIONS.forEach { (path, version) -> if (settings[path.substringBeforeLast('.')] != null) put(path, Json.of(version)) }
        return settings
    }

    private fun put(path: String, value: Json) {
        settings = settings.with(path, value)
    }

    /** Takes the setting at [path] away, and with it [what] where it is set. */
    private fun drop(path: String, what: String) {
        val value = settings[path] ?: return
        if (!value.isEmpty()) lost += what
        settings = settings.without(path)
    }

    private fun Json.isEmpty() = when (this) {
        is Json.Array -> items.isEmpty()
        is Json.Object -> members.isEmpty()
        is Json.Text -> value.isEmpty()
        else -> this !is Json.Flag && this !is Json.Number
    }

    private fun faults(accepted: List<Exclusion>) {
        val ofBoard = exclusions(settings)
        val boardTexts = ofBoard.mapNotNull { it.toKicad10() }
        val sheetTexts = accepted.mapNotNull { it.toKicad10() }
        if (boardTexts.size < ofBoard.size ||
            sheetTexts.size < accepted.size
        ) {
            lost += "Accepted faults of checks that KiCad 10 does not have"
        }
        if (settings["$DESIGN.drc_exclusions"] != null) put("$DESIGN.drc_exclusions", Json.Array(boardTexts))
        if (settings["erc"] != null) put("erc.erc_exclusions", Json.Array(sheetTexts))
    }

    private fun board() {
        drop("$DESIGN.via_stack_presets", "The kinds of via stacks to choose from")
        for ((new, old) in RENAMED) {
            val value = settings["$DESIGN.$new"] ?: continue
            settings = settings.without("$DESIGN.$new")
            put("$DESIGN.$old", value)
        }
        eachOf("$DESIGN.teardrop_parameters") { drops ->
            if (drops.flag("td_enabled") == true) lost += "The teardrops that new pads and vias get"
            drops.without("td_enabled")
        }
        if ("board" !in settings.members) return
        PART_LISTS.forEach { settings = settings.without("$DESIGN.$it") }
        settings = settings.without("board.idf_export")
        IPC_CHOICES.forEach { settings = settings.without("board.ipc2581.$it") }
    }

    private fun netClasses() {
        drop("net_settings.net_chain_netclasses", "The net classes of net chains")
        drop("net_settings.net_chain_classes", "The classes of net chains")
    }

    private fun profiles() = eachOf(PROFILES) { profile ->
        if (profile.number("frequency")?.let { it != USUAL_FREQUENCY } == true) lost += "The frequencies of tuning profiles"
        if (profile.flag("model_solder_mask") == true) lost += "The solder masks in tuning profiles"
        if (profile.number("net_chain_bridge_prop_delay")?.let { it != 0.0 } == true) lost += "The delays of parts in net chains"
        profile.without("frequency").without("model_solder_mask").without("net_chain_bridge_prop_delay")
    }

    private fun partLists(where: String) {
        fun plain(list: Json.Object): Json.Object {
            val isAboutOthers = list.text("filter_scope").let { it != null && it != "reference" }
            val isLost = isAboutOthers && !list.text("filter_string").isNullOrEmpty()
            if (isLost) lost += "Filters of parts lists that are not about references"
            return (if (isLost) list.with("filter_string", Json.Text("")) else list).without("filter_scope")
        }

        fun look(list: Json.Object) = list.without("include_byte_order_mark")
        (settings["$where.bom_settings"] as? Json.Object)?.let { put("$where.bom_settings", plain(it)) }
        (settings["$where.bom_fmt_settings"] as? Json.Object)?.let { put("$where.bom_fmt_settings", look(it)) }
        eachOf("$where.bom_presets", ::plain)
        eachOf("$where.bom_fmt_presets", ::look)
    }

    private fun eachOf(path: String, change: (Json.Object) -> Json.Object) {
        if (settings[path] !is Json.Array) return
        put(path, Json.Array(settings.list(path).map { if (it is Json.Object) change(it) else it }))
    }

    private companion object {
        const val USUAL_FREQUENCY = 1e9

        /** What newer files call settings, and what older ones do. */
        val RENAMED = listOf(
            "rule_severities.line_width" to "rule_severities.text_thickness",
            "rules.min_silk_line_width" to "rules.min_text_thickness",
        )
        val PART_LISTS = listOf("bom_export_filename", "bom_settings", "bom_fmt_settings", "bom_presets", "bom_fmt_presets")
        val IPC_CHOICES = listOf("mode", "sections", "custom_sections", "net_names", "ref_des")

        /** The versions of the parts of the settings. */
        val VERSIONS = listOf(
            "erc.meta.version" to 0,
            "$DESIGN.meta.version" to 2,
            "tuning_profiles.meta.version" to 0,
        )
    }
}
