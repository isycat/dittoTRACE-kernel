package dittotrace.project

import dittotrace.schematic.FieldKind
import dittotrace.schematic.Schematic
import dittotrace.schematic.Sheet
import dittotrace.schematic.mapItems

/** This with each file at the path that [move] gives for its own, which the sheets that show it then name. */
internal fun Schematic.withPaths(move: (path: String) -> String): Schematic {
    val files = files.entries.associate { (path, sheet) ->
        val folder = move(path).substringBeforeLast('/', "")
        move(path) to sheet.mapItems { item ->
            if (item !is Sheet || item.fileName.isEmpty()) return@mapItems item
            val file = settings.pathOf(item.fileName, path)
            if (file.startsWith("../") || file.startsWith("/")) return@mapItems item
            val text = wayTo(folder, move(file))
            item.copy(fields = item.fields.map { if (it.kind == FieldKind.SHEET_FILE) it.withText(text) else it })
        }
    }
    return withFiles(files).withTops(tops.map { it.copy(file = move(it.file)) })
}

/** What a file in [folder] calls the one at [path]. */
private fun wayTo(folder: String, path: String): String {
    val (from, to) = folder.split('/').filter { it.isNotEmpty() } to path.split('/')
    val shared = from.zip(to.dropLast(1)).takeWhile { (a, b) -> a == b }.size
    return (List(from.size - shared) { ".." } + to.drop(shared)).joinToString("/")
}
