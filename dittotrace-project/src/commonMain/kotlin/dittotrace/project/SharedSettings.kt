package dittotrace.project

import dittotrace.board.project.withExclusions
import dittotrace.files.Json
import dittotrace.files.format
import dittotrace.files.newestNetSettings

/**
 * What is said of the circuit and not of a layout: all boards have it from the project file with the settings of the schematic. The
 * sizes of a net class are each board's own, as they depend on what the board is made of; which nets are in the class is shared.
 */
private val SHARED = listOf(
    "text_variables",
    "component_class_settings",
    "net_settings.netclass_patterns",
    "net_settings.netclass_assignments",
    "net_settings.net_colors",
    "net_settings.net_chain_classes",
    "net_settings.net_chain_netclasses",
)

/** Lists of things with names, of which a board has those that it lacks from the shared settings, and the name of the name in them. */
private val NAMED = mapOf(
    "net_settings.classes" to "name",
    "tuning_profiles.tuning_profiles_impedance_geometric" to "profile_name",
)

private const val NET_SETTINGS = "net_settings"

/** The version of project files that KiCad writes. */
private const val SETTINGS_VERSION = 3

internal fun usualSettings(file: String) = Json.Object(
    mapOf("meta" to Json.Object(mapOf("filename" to Json.Text(file.substringAfterLast('/')), "version" to Json.of(SETTINGS_VERSION)))),
)

private fun Project.settingsAt(path: String): Json.Object? =
    files[path]?.let { settingsIn(it) ?: refuse("The settings in $path can not be read") }

/** The settings of the schematic, and those that all boards share, in the form of a `.kicad_pro` file. */
fun Project.settings(): Json.Object = settingsAt(head.settings) ?: usualSettings(head.settings)

/** The settings of [board] in the form of a `.kicad_pro` file: its own rules, with what all boards share. A locked one keeps those it was locked with. */
fun Project.boardSettings(board: ProjectBoard): Json.Object {
    val shared = settings()
    if (board.settingsFile == head.settings) return shared
    val own = settingsAt(board.settingsFile)
        ?: return shared.withExclusions(emptyList()).with("meta.filename", Json.Text(board.settingsFile.substringAfterLast('/')))
    return if (board.isLocked) own else own.withShared(shared)
}

private fun Json.Object.withNewestNets(): Json.Object {
    val nets = this[NET_SETTINGS] as? Json.Object ?: return this
    return with(NET_SETTINGS, newestNetSettings(nets))
}

private fun Json.Object.withShared(shared: Json.Object): Json.Object {
    val from = shared.withNewestNets()
    var result = withNewestNets()
    for (path in SHARED) result = from[path]?.let { result.with(path, it) } ?: result.without(path)
    for ((path, name) in NAMED) result = result.withMissing(path, name, from.list(path))
    return result
}

private fun namesIn(items: List<Json>, name: String) = items.mapNotNullTo(HashSet()) { (it as? Json.Object)?.text(name) }

/** This with those of [others] in the list at [path] that are of names it does not have. */
private fun Json.Object.withMissing(path: String, name: String, others: List<Json>): Json.Object {
    val own = list(path)
    val known = namesIn(own, name)
    val missing = others.filter { (it as? Json.Object)?.text(name)?.let { of -> of !in known } == true }
    return if (missing.isEmpty()) this else with(path, Json.Array(own + missing))
}

/** This with other settings for the schematic and for what all boards share, which goes to the files of all boards that are not locked. */
fun Project.withSettings(settings: Json.Object): Project {
    var result = withSettingsAt(head.settings, settings)
    for (board in head.boards) {
        if (board.isLocked || board.settingsFile == head.settings || board.settingsFile !in files) continue
        result = result.withSettingsAt(board.settingsFile, result.boardSettings(board))
    }
    return result
}

/** This with other [settings] for [board]. What of them all boards share changes for all, and net classes that are new are there for all. */
fun Project.withBoardSettings(board: ProjectBoard, settings: Json.Object): Project {
    if (board.settingsFile == head.settings) return withSettings(settings)
    val before = boardSettings(board)
    val new = settings.withNewestNets()
    var shared = settings().withNewestNets()
    for (path in SHARED) {
        if (new[path] !=
            before.withNewestNets()[path]
        ) {
            shared = new[path]?.let { shared.with(path, it) } ?: shared.without(path)
        }
    }
    for ((path, name) in NAMED) {
        val known = namesIn(before.list(path), name)
        shared = shared.withMissing(path, name, new.list(path).filter { (it as? Json.Object)?.text(name) !in known })
    }
    val saved = withSettingsAt(board.settingsFile, settings)
    return if (shared == settings().withNewestNets()) saved else saved.withSettings(shared)
}

/** Leaves the bytes of a file that says the same already as they are. */
private fun Project.withSettingsAt(path: String, settings: Json.Object): Project =
    if (path in files && settingsAt(path) == settings) this else withFile(path, (settings.format() + "\n").encodeToByteArray())

/**
 * What the settings file of a board says otherwise than all boards share it, by the names of the settings. That comes from a change
 * made with KiCad, which takes each board for a project of its own. It has no effect here, and is lost when the settings are next saved.
 */
fun Project.strayingSettings(board: ProjectBoard): List<String> {
    if (board.isLocked || board.settingsFile == head.settings) return emptyList()
    val own = settingsAt(board.settingsFile)?.withNewestNets() ?: return emptyList()
    val shared = settings().withNewestNets()
    return SHARED.filter { own[it].orNothing() != shared[it].orNothing() }
}

/** Nothing for what KiCad writes where there is nothing. */
private fun Json?.orNothing(): Json? = when (this) {
    Json.Null -> null
    is Json.Object -> takeIf { it.members.isNotEmpty() }
    is Json.Array -> takeIf { it.items.isNotEmpty() }
    else -> this
}
