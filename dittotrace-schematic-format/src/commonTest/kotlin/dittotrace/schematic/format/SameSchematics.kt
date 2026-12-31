package dittotrace.schematic.format

import dittotrace.drawing.StyledText
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Group
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Spin
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextTable
import dittotrace.schematic.files.SchematicFile
import dittotrace.schematic.files.readSchematicFile
import dittotrace.schematic.files.saveSheet
import dittotrace.schematic.files.writeSchematicFile
import dittotrace.schematic.renamed

/** All files of a [schematic] in our format, by their paths. */
internal fun sheetFiles(schematic: Schematic, shelves: SheetShelves, named: Set<Uuid> = emptySet()): Map<String, ByteArray> =
    schematic.files.keys.associateWith { writeSheetFile(schematic, it, shelves, named) }

/** The shelves as they are after their files were read again. */
internal fun SheetShelves.readAgain() = SheetShelves(SymbolShelf.of(symbols.toByteArrays()), files)

/** The [schematic] after it was written in our format and read again. */
internal fun saved(schematic: Schematic): Schematic {
    val shelves = SheetShelves().updated(schematic)
    return readSheetFiles(sheetFiles(schematic, shelves), schematic.tops, schematic.settings, shelves.readAgain()).schematic
}

/** What is on only one of two schematics, by the sheets it is on. What programs name as they like has no part in this. */
internal fun differences(before: Schematic, after: Schematic): Map<String, Pair<List<String>, List<String>>> =
    (before.files.keys + after.files.keys).associateWith { path ->
        val first = before.files[path]?.let { said(before, path) }.orEmpty().toMutableList()
        val second = ArrayList<String>()
        for (item in after.files[path]?.let { said(after, path) }.orEmpty()) if (!first.remove(item)) second += item
        first to second
    }.filterValues { (first, second) -> first.isNotEmpty() || second.isNotEmpty() }

/** All that the file at [path] says, one text for each item. */
private fun said(schematic: Schematic, path: String): List<String> {
    val sheet = readSchematicFile(saveSheet(schematic, path)).sheet
    val saying = Saying(schematic, path, sheet)
    val items = ArrayList<SchematicItem>().also { all -> sheet.items.forEach { _, item -> all += item } }
    val texts = items.filter { it !is Group }.associate { it.id to saying.of(it) }
    val groups = items.filterIsInstance<Group>().map { group ->
        saying.plain(group.copy(id = Uuid.NIL, members = setOf(Uuid.NIL))) + group.members.map { texts[it] ?: "a group" }.sorted()
    }
    return listOf(saying.head()) + texts.values + groups
}

private class Saying(private val schematic: Schematic, private val path: String, private val sheet: SheetFile) {
    /** The places that the file is shown at. What it is in other projects is not kept. */
    private val places = schematic.hierarchy.showing(path).mapTo(HashSet()) { it.path }

    fun plain(item: SchematicItem): String = text(SheetFile(Uuid.NIL, items = Table.of(listOf(item))))

    fun head(): String = text(sheet.copy(symbols = emptyMap(), items = Table(), busAliases = sheet.busAliases.sortedBy { it.name }))

    private fun text(sheet: SheetFile) = writeSchematicFile(SchematicFile(sheet)).decodeToString()

    fun of(item: SchematicItem): String = when (item) {
        is Symbol -> of(item)
        is Sheet -> of(item)
        is Line -> {
            val isTurned = item.kind != Line.Kind.NOTE && item.end < item.start
            plain(item.copy(id = Uuid.NIL, start = if (isTurned) item.end else item.start, end = if (isTurned) item.start else item.end))
        }
        is TextTable -> plain(item.copy(id = Uuid.NIL, cells = item.cells.map { it.copy(id = Uuid.NIL) }))
        is Label -> plain(item.copy(id = Uuid.NIL, content = item.spin.shown(item.content)))
        else -> plain(item.renamed(Uuid.NIL))
    }

    /** A text as KiCad shows it, where its file has it to another side than the label goes. */
    private fun Spin.shown(content: StyledText) = content.copy(format = applyTo(content.format))

    private fun of(symbol: Symbol): String {
        val library = sheet.librarySymbol(symbol)
        val pins = symbol.countedPins(library).sortedWith(
            compareBy({
                it.first.number
            }, { it.second }),
        ).map { it.first.copy(id = Uuid.NIL) }
        val fields = symbol.fields.filterNot { it.kind != FieldKind.USER && it.text.isEmpty() && !it.isVisible }
        val file = library?.let { SymbolFile.of(it, symbol.source.name).sameness.decodeToString() }
        val instances = symbol.instances.filter { it.path in places }
        // KiCad's files give the reference and the unit of the first instance to the symbol, whichever project that is of.
        val own = fields.map { if (it.kind == FieldKind.REFERENCE) it.withText(instances.firstOrNull()?.reference ?: it.text) else it }
        val unit = instances.firstOrNull()?.unit ?: symbol.unit
        return plain(symbol.copy(localName = null, unit = unit, pins = pins, fields = own, instances = instances)) + file.orEmpty()
    }

    private fun of(sheet: Sheet): String {
        val file = schematic.settings.pathOf(sheet.fileName, path)
        return plain(
            sheet.copy(
                fields = sheet.fields.map { if (it.kind == FieldKind.SHEET_FILE) it.withText(file) else it },
                pins = sheet.pins.map {
                    it.copy(id = Uuid.NIL, content = it.side.spin.shown(it.content))
                }.sortedWith(compareBy({ it.side }, { it.at }, { it.name })),
                instances = sheet.instances.filter { it.path in places }.sortedBy { it.path },
            ),
        )
    }
}
