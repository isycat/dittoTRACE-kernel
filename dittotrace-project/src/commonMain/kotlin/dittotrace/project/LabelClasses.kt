package dittotrace.project

import dittotrace.schematic.connectivity.Connectivity
import dittotrace.schematic.connectivity.hasLabelClasses
import dittotrace.schematic.files.withSchematicSettings
import dittotrace.schematic.format.OpenedSheets
import dittotrace.settings.format.sharedByBoards

/**
 * This where nets are in the classes that labels and areas of the schematic give them now, and in none that these gave before. All
 * boards share that but for locked ones, which keep what they have. Without a schematic nobody knows better than the files.
 * [connectivity] works out the nets, where there is anything to work out: with the same one each time, an edit costs little.
 */
fun Project.withLabelClasses(connectivity: Connectivity): Project {
    val opened = read.schematic.value ?: return this
    val schematic = opened.schematic
    val classes = schematic.settings.netClasses
    if (classes.labels.isEmpty() && !schematic.hasLabelClasses) return this
    val now = connectivity.update(schematic).withLabelClasses(classes)
    if (now == classes) return this
    val changed = schematic.withSettings(schematic.settings.copy(netClasses = now))
    val settings = head.settings.withSchematicSettings("", changed.settings.copy(project = "", folder = "")).sharedByBoards()
    return Project(head, files, read.with(OpenedSheets(changed, opened.shelves), read.savedPinIds)).withShared(settings)
}
