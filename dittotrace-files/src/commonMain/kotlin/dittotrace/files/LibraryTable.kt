package dittotrace.files

import dittotrace.syntax.Keywords
import dittotrace.syntax.Layout
import dittotrace.syntax.SyntaxError
import dittotrace.syntax.SyntaxReader
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.Token
import dittotrace.syntax.int
import dittotrace.syntax.list

/** The names that a design gives to libraries, and where each library is. */
data class LibraryTable(val kind: Kind, val rows: List<Row> = emptyList()) {
    enum class Kind(internal val word: String, val fileName: String) {
        SYMBOLS("sym_lib_table", "sym-lib-table"),
        FOOTPRINTS("fp_lib_table", "fp-lib-table"),
        DESIGN_BLOCKS("design_block_lib_table", "design-block-lib-table"),
    }

    /** One library, or another table where its [type] is [NESTED]. [options] holds `name=value` pairs, see [libraryOptions]. */
    data class Row(
        val name: String,
        val uri: String,
        val type: String = "KiCad",
        val options: String = "",
        val description: String = "",
        val isDisabled: Boolean = false,
        val isHidden: Boolean = false,
    )

    fun row(name: String): Row? = rows.find { it.name == name }

    fun toFile(): ByteArray = SyntaxWriter(Layout.LIBRARY_TABLE).run {
        list(kind.word) {
            list("version") { int(VERSION) }
            for (row in rows) list("lib") { row(row) }
        }
        finish()
    }

    private fun SyntaxWriter.row(row: Row) {
        list("name") { string(row.name) }
        list("type") { string(row.type) }
        list("uri") { string(row.uri.replace('\\', '/')) }
        list("options") { string(row.options) }
        list("descr") { string(row.description) }
        if (row.isDisabled) list("disabled") {}
        if (row.isHidden) list("hidden") {}
    }

    companion object {
        /** The type of a row that stands for the rows of another table. */
        const val NESTED: String = "Table"
        private const val VERSION = 7

        /** Reads a table, or stops with a [SyntaxError]. */
        fun parse(file: ByteArray): LibraryTable = TableReader(file).table()
    }
}

/** The pairs in the options of a library: they are split by bars, of which one in a value has a backslash before it. */
fun libraryOptions(text: String): Map<String, String> {
    val pairs = mutableListOf(StringBuilder())
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("\\|", i) -> pairs.last().append(text[++i])
            text[i] == '|' -> pairs += StringBuilder()
            pairs.last().isNotEmpty() || !text[i].isWhitespace() -> pairs.last().append(text[i])
        }
        i++
    }
    return pairs.map { it.toString() }.filter { it.isNotEmpty() }.associate { it.substringBefore('=') to it.substringAfter('=', "") }
}

/** The text that [libraryOptions] reads as [options]. */
fun libraryOptions(options: Map<String, String>): String = options.keys.sorted().joinToString("|") { name ->
    val value = options.getValue(name).replace("|", "\\|")
    if (value.isEmpty()) name else "$name=$value"
}

private class TableReader(file: ByteArray) {
    private val syntax = SyntaxReader(file, WORDS, hasBars = false)

    fun table(): LibraryTable {
        expect(Token.OPEN)
        syntax.next()
        val kind = LibraryTable.Kind.entries.find { it.word == word() } ?: fail()
        val rows = mutableListOf<LibraryTable.Row>()
        while (syntax.next() == Token.OPEN) {
            syntax.next()
            when (word()) {
                "version" -> if (rows.isEmpty()) value() else fail()
                "lib" -> rows += row()
                else -> fail()
            }
        }
        if (syntax.token != Token.CLOSE) fail()
        expect(Token.END)
        return LibraryTable(kind, rows)
    }

    private fun row(): LibraryTable.Row {
        var row = LibraryTable.Row("", "", "")
        while (syntax.next() == Token.OPEN) {
            syntax.next()
            row = when (word()) {
                "name" -> row.copy(name = value())
                "type" -> row.copy(type = value())
                "uri" -> row.copy(uri = value())
                "options" -> row.copy(options = value())
                "descr" -> row.copy(description = value())
                "hidden" -> row.copy(isHidden = true).also { expect(Token.CLOSE) }
                "disabled" -> row.copy(isDisabled = true).also { expect(Token.CLOSE) }
                else -> fail()
            }
        }
        if (syntax.token != Token.CLOSE) fail()
        return row
    }

    private fun word(): String? = if (syntax.keyword == Keywords.NONE) null else WORDS[syntax.keyword]

    private fun value(): String {
        val text = when (syntax.next()) {
            Token.STRING -> plain(syntax.rawText())
            Token.WORD, Token.NUMBER -> syntax.text()
            else -> fail()
        }
        expect(Token.CLOSE)
        return text
    }

    /** Only these escapes are undone, so that a path that was typed with backslashes stays as it is. */
    private fun plain(text: String): String = if ('\\' in text) {
        ESCAPE.replace(text) {
            when (val mark = it.value[1]) {
                'n' -> "\n"
                'r' -> "\r"
                '\\', '"' -> mark.toString()
                else -> it.value
            }
        }
    } else {
        text
    }

    private fun expect(token: Token) {
        if (syntax.next() != token) fail()
    }

    private fun fail(): Nothing = syntax.fail(if (syntax.token == Token.END) "the table stops too early" else "this has no place here")

    private companion object {
        val WORDS = Keywords(
            LibraryTable.Kind.entries.map { it.word } +
                listOf("version", "lib", "name", "type", "uri", "options", "descr", "hidden", "disabled"),
        )
        val ESCAPE = Regex("""\\[\s\S]""")
    }
}
