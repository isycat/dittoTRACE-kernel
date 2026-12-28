package dittotrace.schematic.format

import dittotrace.drawing.format.PartFileError
import dittotrace.drawing.format.partFileName
import dittotrace.drawing.format.readPartFile
import dittotrace.model.LibraryId
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.Schematic
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.files.readSymbolLibrary
import dittotrace.schematic.files.writeSymbolLibrary

/** One symbol file of a project: a symbol of a library as sheets have it. */
internal class SymbolFile(val symbol: LibrarySymbol, private val read: ByteArray? = null) {
    /** What is the same for two files that are the same. */
    val sameness by lazy { writeSymbolLibrary(listOf(symbol)) }

    /** The file as it is written. One that was read stays as it was, whichever program wrote it, until something in it changes. */
    fun toByteArray(): ByteArray = read ?: sameness

    fun isSame(other: SymbolFile): Boolean = this === other || sameness.contentEquals(other.sameness)

    companion object {
        /** The file for the [symbol] that placed ones call [name]. */
        fun of(symbol: LibrarySymbol, name: String): SymbolFile =
            SymbolFile(symbol.copy(id = LibraryId.parseRepaired(name).copy(library = ""), parent = null).ordered())

        fun read(bytes: ByteArray): SymbolFile? =
            readSymbolLibrary(bytes).symbols.values.singleOrNull()?.let { SymbolFile(it.ordered(), bytes) }
    }
}

/**
 * The symbol files of a project. They are named after what is in them when they are first made, and then keep that name: a symbol that
 * changes on all sheets changes in its file, and one that changes on some gets a file of its own.
 */
class SymbolShelf private constructor(private val files: Map<String, SymbolFile>, private val known: Map<Key, Known>) {
    constructor() : this(emptyMap(), emptyMap())

    /** A symbol of a library as the sheet in the file at [sheet] calls it, with the [name] that it has in the library. */
    internal data class Key(val sheet: String, val libraryName: String, val name: String)

    /** The symbol as it was last seen, and the name of its file. */
    internal class Known(val symbol: LibrarySymbol, val file: String)

    internal fun find(name: String): SymbolFile? = files[name]

    /** The name of the file of the library symbol that [symbol] is drawn from; null where the sheet has none. */
    internal fun nameOf(sheet: String, symbol: Symbol): String? = known[keyOf(sheet, symbol)]?.file

    /** The names of all files, with what is in them. */
    fun toByteArrays(): Map<String, ByteArray> = files.keys.sorted().associateWith { files.getValue(it).toByteArray() }

    /** The shelf that knows the [sheets] that were just read, whose symbols have the files that [read] says. */
    internal fun with(read: Map<Key, Known>): SymbolShelf = SymbolShelf(files, known + read)

    /** The shelf with just the files that the sheets of the [schematic] need. */
    fun updated(schematic: Schematic): SymbolShelf = Update(schematic).shelf()

    private inner class Update(private val schematic: Schematic) {
        private val alike = HashMap<Int, MutableList<SymbolFile>>()
        private val names = HashMap<SymbolFile, String>()

        /** The first file that is the same as this. */
        private fun SymbolFile.first(): SymbolFile {
            val all = alike.getOrPut(sameness.contentHashCode()) { ArrayList() }
            return all.find(::isSame) ?: also(all::add)
        }

        fun shelf(): SymbolShelf {
            for (name in files.keys.sorted()) names.getOrPut(files.getValue(name).first()) { name }
            val wanted = LinkedHashMap<Key, Pair<LibrarySymbol, SymbolFile>>()
            for (path in schematic.files.keys.sorted()) wanted += wantedBy(path, schematic.files.getValue(path))
            val used = wanted.values.mapNotNullTo(HashSet()) { names[it.second] }
            for ((key, found) in wanted) {
                val file = found.second
                if (file in names) continue
                // The file it had is still its own where nobody else needs that as it was.
                val name = known[key]?.file?.takeIf { it in files && it !in used }
                    ?: partFileName(key.name, file.sameness) { it !in used && it !in files }
                names[file] = name
                used += name
            }
            return SymbolShelf(
                wanted.values.associate { (_, file) ->
                    names.getValue(file) to
                        (names.getValue(file).let(files::get)?.takeIf(file::isSame) ?: file)
                },
                wanted.mapValues { (_, found) -> Known(found.first, names.getValue(found.second)) },
            )
        }

        private fun wantedBy(path: String, sheet: SheetFile): Map<Key, Pair<LibrarySymbol, SymbolFile>> {
            val keys = sortedKeys(path, sheet)
            return keys.associateWith { key ->
                val symbol = sheet.symbols.getValue(key.libraryName)
                val before = known[key]?.takeIf { it.symbol === symbol }?.let { files[it.file] }
                symbol to (before ?: SymbolFile.of(symbol, key.name)).first()
            }
        }

        private fun sortedKeys(path: String, sheet: SheetFile): List<Key> {
            val keys = HashSet<Key>()
            sheet.items.forEach { _, item -> if (item is Symbol && item.libraryName in sheet.symbols) keys += keyOf(path, item) }
            return keys.sortedWith(compareBy({ it.name }, { it.libraryName }))
        }
    }

    companion object {
        internal fun keyOf(sheet: String, symbol: Symbol) = Key(sheet, symbol.libraryName, symbol.source.name)

        /** The shelf of a project with these [files], by their names. */
        fun of(files: Map<String, ByteArray>): SymbolShelf {
            val read = files.mapValues { (name, bytes) ->
                readPartFile(name) { SymbolFile.read(bytes) } ?: throw PartFileError(name, "There should be one symbol in the file")
            }
            return SymbolShelf(read, emptyMap())
        }
    }
}
