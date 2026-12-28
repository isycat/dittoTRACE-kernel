package dittotrace.schematic.files

import dittotrace.files.KicadFormat
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.anyText
import dittotrace.files.int
import dittotrace.files.knowBars
import dittotrace.files.leave
import dittotrace.files.lists
import dittotrace.files.open
import dittotrace.files.unexpected
import dittotrace.schematic.LibrarySymbol
import dittotrace.syntax.SyntaxError
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.Token
import dittotrace.syntax.int
import dittotrace.syntax.list

/** The symbols of a library file, by name. [warnings] say which could not be read. */
class SymbolLibrary(val symbols: Map<String, LibrarySymbol>, val warnings: List<String> = emptyList()) {
    /** False where some symbol could not be read: to write the library in place of its file would lose that symbol. */
    val isWhole: Boolean get() = warnings.isEmpty()
}

/** Reads a `.kicad_sym` file. A symbol that cannot be read is left out, and [SymbolLibrary.warnings] says why. */
fun readSymbolLibrary(bytes: ByteArray): SymbolLibrary {
    val reader = KicadReader(bytes, PLACES)
    reader.header(Word.KICAD_SYMBOL_LIB)
    reader.knowBars(reader.version >= Versions.BARS_IN_LIBRARIES)
    val symbols = linkedMapOf<String, LibrarySymbol>()
    reader.lists {
        when (it) {
            Word.GENERATOR, Word.GENERATOR_VERSION -> {
                reader.anyText()
                reader.close()
            }
            Word.HOST -> reader.skip()
            Word.SYMBOL -> {
                reader.checkVersion()
                val outside = reader.depth - 1
                try {
                    val symbol = SymbolReader(reader).read()
                    symbols[symbol.name] = symbol
                } catch (error: SyntaxError) {
                    reader.warnings += "A symbol was left out: ${error.message}"
                    reader.leave(outside)
                }
            }
            else -> reader.unexpected()
        }
    }
    while (true) {
        val parentless = symbols.values.find { it.parent != null && it.parent !in symbols } ?: break
        reader.warnings += "A symbol was left out: ${parentless.name} is made from ${parentless.parent}, which is not here"
        symbols -= parentless.name
    }
    return SymbolLibrary(symbols, reader.warnings)
}

/** Reads the first words of a file, up to its version. */
internal fun KicadReader.header(kind: Word) {
    open(kind)
    open(Word.VERSION)
    version = int()
    close()
}

/** Stops at a file from a version of KiCad newer than this one knows. */
internal fun KicadReader.checkVersion() {
    if (version > Versions.WRITTEN) fail("the file is of version $version, newer than ${Versions.WRITTEN}")
}

/** Writes a `.kicad_sym` file: symbols before those made from them, and by name. */
fun writeSymbolLibrary(symbols: Collection<LibrarySymbol>, format: KicadFormat = KicadFormat.KICAD_11): ByteArray {
    val byName = symbols.associateBy { it.name }
    fun depth(symbol: LibrarySymbol): Int = generateSequence(symbol) { byName[it.parent] }.take(byName.size + 1).count()
    val writer = SyntaxWriter()
    writer.list("kicad_symbol_lib") {
        version("kicad_symbol_editor", format.symbolLibraries, format)
        for (symbol in symbols.sortedWith(compareBy({ depth(it) }, { it.name }))) symbol(symbol.limitedTo(format).symbol)
    }
    return writer.finish()
}
