package dittotrace.project

import dittotrace.board.format.BoardContents
import dittotrace.board.project.exclusions
import dittotrace.board.project.withExclusions
import dittotrace.files.Json
import dittotrace.files.format
import dittotrace.schematic.checks.Exclusion
import dittotrace.settings.format.BoardSettings
import dittotrace.settings.format.ownOfBoard
import dittotrace.settings.format.sharedByBoards
import dittotrace.settings.format.toFreeze
import dittotrace.settings.format.withFrozen
import dittotrace.settings.format.withOwn

private const val EXCLUSIONS = "board.design_settings.drc_exclusions"
private const val SEVERITIES = "board.design_settings.rule_severities"

/** What all boards share for [contents]: what they had when they were locked, where they are. */
private fun Project.sharedFor(contents: BoardContents): Json.Object = contents.frozen?.let(head.settings::withFrozen) ?: head.settings

/**
 * The settings of [board] in the form of a `.kicad_pro` file: its own rules, with what all boards share. A locked one keeps those it
 * was locked with.
 */
fun Project.boardSettings(board: ProjectBoard): Json.Object {
    val contents = opened(board).contents
    val all = sharedFor(contents).withOwn(contents.settings.settings)
    return if (contents.accepted.isEmpty()) all else all.withExclusions(contents.accepted)
}

/** The design rules that were written for [board], as a `.kicad_dru` file has them. */
fun Project.boardRules(board: ProjectBoard): String? = opened(board).contents.settings.rules

/** This with other settings for the schematic and for what all boards share. Boards that are locked keep what they have. */
fun Project.withSettings(settings: Json.Object): Project {
    val saved = withShared(settings.sharedByBoards())
    return if (saved === this) this else Project(saved.head, saved.files, saved.read.withSchematicOf(saved.head, saved.files))
}

/** This with other shared [settings], which its schematic has already. */
internal fun Project.withShared(settings: Json.Object): Project {
    if (settings == head.settings) return this
    val changed = head.copy(settings = settings)
    if (settings.toFreeze() == head.settings.toFreeze()) return with(changed)
    // The copper of all boards follows from this.
    val left = files - head.boards.filter { !it.isLocked }.map { it.cacheFile }.toSet()
    return Project(changed, left, read.withBoardsOf(changed, left))
}

/** This without the faults that are accepted, which are held apart. */
internal fun Json.Object.withoutExclusions(): Json.Object = without(EXCLUSIONS)

/** This with other [settings] and [rules] for [board]. What of them all boards share changes for all. */
fun Project.withBoardSettings(board: ProjectBoard, settings: Json.Object, rules: String? = boardRules(board)): Project {
    val before = opened(board)
    if (before.contents.frozen != null) refuse("The board ${board.name} is locked")
    val own = BoardSettings(settings.ownOfBoard().withoutExclusions(), rules)
    val contents = BoardContents(before.board, own, exclusions(settings))
    val old = before.contents.settings
    val isSameCopper = own.settings.without(SEVERITIES) == old.settings.without(SEVERITIES) && rules == old.rules
    val shared = withSettings(settings)
    val hasCopper = before.hasCopper && isSameCopper && shared.head.settings.toFreeze() == head.settings.toFreeze()
    return shared.withContents(mapOf(board to contents)) { hasCopper }
}

/** This with [faults] as those of the schematic that are accepted. */
fun Project.withAccepted(faults: List<Exclusion>): Project = with(head.copy(accepted = faults))

/**
 * What would be other for a locked [board] if it were not: the names of the settings that all boards share and that changed since,
 * as they are in a `.kicad_pro` file.
 */
fun Project.changedSince(board: ProjectBoard): List<String> {
    val before = opened(board).contents.frozen ?: return emptyList()
    val now = head.settings.toFreeze()
    fun parts(json: Json.Object) = json.members.flatMap { (name, value) ->
        if (value is Json.Object) value.members.map { "$name.${it.key}" to it.value } else listOf(name to value)
    }.toMap()
    val (old, new) = parts(before) to parts(now)
    return (old.keys + new.keys).filter { old[it]?.format() != new[it]?.format() }.sorted()
}
