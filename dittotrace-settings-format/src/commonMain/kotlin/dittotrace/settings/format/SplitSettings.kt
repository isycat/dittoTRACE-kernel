package dittotrace.settings.format

import dittotrace.files.Json
import dittotrace.files.newestNetSettings

/** What of a project file is about one board, and not about the design. */
private val OF_BOARD = listOf("board", "pcbnew", "tuning_profiles", "time_domain_parameters")

/** What other files say, or what nothing is lost with. */
private val ELSEWHERE = listOf("meta", "sheets", "boards", "schematic.top_level_sheets")

private const val NETS = "net_settings"
private const val NAME = "name"
private val SIZES = ClassSizeTable.all.map { it.path }

private fun Json.Object.withNewestNets(): Json.Object {
    val nets = this[NETS] as? Json.Object ?: return this
    return with(NETS, newestNetSettings(nets))
}

private const val OLD_SILK_LINE = DESIGN + "rules.min_text_thickness"
private const val SILK_LINE = DESIGN + "rules.min_silk_line_width"

/** This with the name of today for what KiCad called otherwise once. The name of today counts where both are there. */
private fun Json.Object.withoutOldNames(): Json.Object {
    val old = this[OLD_SILK_LINE] ?: return this
    return without(OLD_SILK_LINE).let { if (it[SILK_LINE] == null) it.with(SILK_LINE, old) else it }
}

private fun Json.Object.only(names: (String) -> Boolean) = Json.Object(members.filterKeys(names))

/** Each net class with only those of its members that [isKept]. */
private fun Json.Object.classes(isKept: (String) -> Boolean): Json =
    Json.Array(list(CLASSES).filterIsInstance<Json.Object>().map { entry -> entry.only { it == NAME || isKept(it) } })

/** What this `.kicad_pro` file says that is one board's own. */
fun Json.Object.ownOfBoard(): Json.Object {
    val newest = withNewestNets().withoutOldNames().withoutOldZoneNames()
    val own = newest.only { it in OF_BOARD }
    return if (newest[CLASSES] == null) own else own.with(CLASSES, newest.classes { it in SIZES })
}

/** What this `.kicad_pro` file says that the schematic and all boards of a project share. */
fun Json.Object.sharedByBoards(): Json.Object {
    val newest = ELSEWHERE.fold(withNewestNets().only { it !in OF_BOARD }) { json, path -> json.without(path) }
    return if (newest[CLASSES] == null) newest else newest.with(CLASSES, newest.classes { it !in SIZES })
}

/** These settings, which all boards share, with those that are one board's [own]. */
fun Json.Object.withOwn(own: Json.Object): Json.Object {
    val mine = list(CLASSES).filterIsInstance<Json.Object>()
    val others = own.list(CLASSES).filterIsInstance<Json.Object>().associateBy { it.text(NAME) }
    val all = withAll(own)
    if (others.isEmpty()) return if (mine.isEmpty()) all else all.with(CLASSES, Json.Array(mine))
    val known = mine.mapTo(HashSet()) { it.text(NAME) }
    val classes =
        mine.map { entry -> others[entry.text(NAME)]?.let(entry::withAll) ?: entry } +
            others.filterKeys { it !in known }.values.map { it.withDefaultPriority() }
    return all.with(CLASSES, Json.Array(classes))
}
