package dittotrace.schematic.files

import dittotrace.files.KicadFormat
import dittotrace.model.EmbeddedFiles
import dittotrace.model.UuidPath
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Schematic
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.mapItems

/** The bytes of the file at [path]. The first sheet at the top also holds the chains of nets and the embedded files. */
fun saveSheet(schematic: Schematic, path: String): ByteArray = saveSheet(schematic, path, KicadFormat.KICAD_11).bytes

/** The bytes of a file as a version of KiCad can hold it, and what was [lost] of it on the way. */
class SavedSheet(val bytes: ByteArray, val lost: Set<SheetLoss>)

/** The file at [path] for [format]. */
fun saveSheet(schematic: Schematic, path: String, format: KicadFormat): SavedSheet {
    val top = schematic.tops.find { it.file == path }
    val isFirst = top != null && top === schematic.tops.first()
    val file = SchematicFile(
        SheetSaving(schematic, path).sheet(),
        page = top?.page,
        files = if (isFirst) schematic.embedded else EmbeddedFiles.NONE,
        netChains = if (isFirst) schematic.netChains else emptyList(),
    )
    val older = file.limitedTo(format)
    return SavedSheet(write(older.file, hasEmbeddedFiles = isFirst, format), older.lost)
}

/** Brings what symbols and sheets say of their places to how the file at [path] is shown now. */
private class SheetSaving(private val schematic: Schematic, private val path: String) {
    private val hierarchy = schematic.hierarchy
    private val speaker = hierarchy.first(path)?.path
    private val valid = hierarchy.showing(path).mapTo(HashSet()) { it.path }
    private val tops = schematic.tops.mapTo(HashSet()) { it.id }
    private val project = schematic.settings.project

    fun sheet(): SheetFile = schematic.files.getValue(path).mapItems { item ->
        when (item) {
            is Symbol -> saved(item)
            is Sheet -> saved(item)
            else -> item
        }
    }

    /** Whether [place] is in this project, and not in another one that shows the same file. */
    private fun isOwn(place: UuidPath) = place.steps.firstOrNull() in tops

    private fun isKept(place: UuidPath) = !isOwn(place) || place in valid

    private fun suffix(place: UuidPath) = if (schematic.settings.usesReferenceSuffixes) hierarchy[place]?.referenceSuffix.orEmpty() else ""

    private fun saved(it: SymbolInstance): SymbolInstance = when {
        !isOwn(it.path) -> it
        it.reference.endsWith('?') -> it.copy(project = project)
        else -> it.copy(project = project, reference = it.reference + suffix(it.path))
    }

    private fun saved(symbol: Symbol): Symbol {
        val instances = symbol.instances.filter { isKept(it.path) }.map(::saved)
        val first = speaker?.let(symbol::instance) ?: return symbol.copy(instances = instances)
        val fields = symbol.fields.map { if (it.kind == FieldKind.REFERENCE) it.withText(first.reference) else it }
        return symbol.copy(instances = instances, unit = first.unit, fields = fields)
    }

    private fun saved(sheet: Sheet): Sheet = sheet.copy(
        instances = sheet.instances.filter { isKept(it.path) }.map { if (isOwn(it.path)) it.copy(project = project) else it },
    )
}
