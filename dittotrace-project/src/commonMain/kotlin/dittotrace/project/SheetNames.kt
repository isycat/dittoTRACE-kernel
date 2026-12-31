package dittotrace.project

import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.Schematic
import dittotrace.schematic.format.ShownSheet
import dittotrace.schematic.format.fileText
import dittotrace.schematic.format.sheetsShownBy
import dittotrace.yaml.YamlError

/** What the files of the sheets at the top are called, for which boards know no way but the empty one. With several, it can be any. */
private fun ofTops(files: List<String>): Map<UuidPath, String> =
    files.singleOrNull()?.let { mapOf(UuidPath(emptyList()) to it.substringAfterLast('/')) }.orEmpty()

/** What the files of all sheets are called on the sheets that show them, by the ways to them that parts on boards have. */
internal fun Schematic.sheetNames(): Map<UuidPath, String> {
    val names = HashMap(ofTops(tops.map { it.file }))
    for (place in hierarchy.places) place.sheet?.let { names[UuidPath(place.path.steps.drop(1))] = it.fileName }
    return names
}

/** The same as [Schematic.sheetNames] for the schematic in the [files], which is found without reading all of it. */
internal fun sheetNames(head: ProjectHead, files: Map<String, ByteArray>): Map<UuidPath, String> {
    val sheets = sheetFiles(head, files::get)
    val names = HashMap(ofTops(head.sheets.map { it.file }))
    val shown = HashMap<String, List<ShownSheet>>()

    fun shownBy(path: String): List<ShownSheet> = shown.getOrPut(path) {
        try {
            sheets[path]?.let(::sheetsShownBy).orEmpty()
        } catch (_: YamlError) {
            // Reading the schematic tells what is wrong with it.
            emptyList()
        }
    }

    fun add(path: String, above: List<String>, steps: List<Uuid>) {
        for (sheet in shownBy(path)) {
            val way = steps + sheet.id
            names[UuidPath(way)] = fileText(path, sheet.file)
            if (sheet.file !in above) add(sheet.file, above + sheet.file, way)
        }
    }
    for (top in head.sheets) add(top.file, listOf(top.file), emptyList())
    return names
}
