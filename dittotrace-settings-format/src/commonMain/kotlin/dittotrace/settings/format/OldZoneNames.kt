package dittotrace.settings.format

import dittotrace.files.Json

private const val ZONES = DESIGN + "defaults.zones."

private class OldName(val old: String, val today: String, private val words: List<String>? = null) {
    /** What [value] is under the name of today: a word is the number that KiCad has for it. */
    fun today(value: Json): Json? = if (words == null) {
        value as? Json.Number
    } else {
        words.indexOf((value as? Json.Text)?.value).takeIf { it >= 0 }?.let(Json::of)
    }
}

/** What dittoTRACE called the values of new copper areas until December 2026, which KiCad doesn't know. */
private val OLD_NAMES = listOf(
    OldName("thermal_gap", "thermal_relief_gap"),
    OldName("thermal_width", "thermal_relief_spoke_width"),
    OldName("pads", "pad_connection", listOf("NONE", "SPOKES", "SOLID", "SPOKES_FOR_HOLES")),
    OldName("islands", "remove_islands", listOf("REMOVE", "KEEP", "REMOVE_SMALL")),
)

/** This with KiCad's names for what new copper areas are like. Those count where both are there. */
internal fun Json.Object.withoutOldZoneNames(): Json.Object = OLD_NAMES.fold(this) { json, name ->
    val old = json[ZONES + name.old] ?: return@fold json
    val left = json.without(ZONES + name.old)
    val today = name.today(old)
    if (today == null || left[ZONES + name.today] != null) left else left.with(ZONES + name.today, today)
}
