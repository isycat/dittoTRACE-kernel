package dittotrace.schematic.files

import dittotrace.drawing.Color
import dittotrace.drawing.Paper
import dittotrace.drawing.TitleBlock
import dittotrace.files.KicadFormat
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.anyText
import dittotrace.files.color
import dittotrace.files.currentName
import dittotrace.files.embeddedFiles
import dittotrace.files.flag
import dittotrace.files.id
import dittotrace.files.int
import dittotrace.files.knowBars
import dittotrace.files.lists
import dittotrace.files.onlyColor
import dittotrace.files.onlyFlag
import dittotrace.files.onlyId
import dittotrace.files.onlyText
import dittotrace.files.open
import dittotrace.files.paper
import dittotrace.files.text
import dittotrace.files.titleBlock
import dittotrace.files.unexpected
import dittotrace.model.EmbeddedFiles
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.model.withBracedOverbars
import dittotrace.netlist.text
import dittotrace.schematic.BusAlias
import dittotrace.schematic.Group
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.NetChain
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SheetFile
import dittotrace.schematic.SheetInstance
import dittotrace.schematic.SymbolInstance
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.Token
import dittotrace.syntax.flag
import dittotrace.syntax.int
import dittotrace.syntax.list

/** What files before version 7 of KiCad kept of a symbol's place in the hierarchy, all in the outermost file. */
data class OldSymbolInstance(val instance: SymbolInstance, val value: String, val footprint: String)

/** A `.kicad_sch` file: a sheet, and what the outermost sheet keeps for the whole schematic. */
data class SchematicFile(
    val sheet: SheetFile,
    /** False for old files, whose sheet has been given a new id. */
    val hasId: Boolean = true,
    val version: Int = Versions.WRITTEN,
    /** The number of the outermost sheet's page; null where this is not that sheet. */
    val page: String? = null,
    val files: EmbeddedFiles = EmbeddedFiles.NONE,
    val netChains: List<NetChain> = emptyList(),
    val sheetInstances: List<SheetInstance> = emptyList(),
    val symbolInstances: List<OldSymbolInstance> = emptyList(),
    val warnings: List<String> = emptyList(),
)

/** Reads a `.kicad_sch` file. */
fun readSchematicFile(bytes: ByteArray): SchematicFile = SchematicFileReader(KicadReader(bytes, PLACES)).read()

private class SchematicFileReader(private val reader: KicadReader) {
    private var id: Uuid? = null
    private var paper = Paper(Paper.Size.A4)
    private var titleBlock = TitleBlock.NONE
    private val symbols = linkedMapOf<String, LibrarySymbol>()
    private val items = mutableListOf<SchematicItem>()
    private val aliases = mutableListOf<BusAlias>()
    private var files = EmbeddedFiles.NONE
    private var page: String? = null
    private val netChains = mutableListOf<NetChain>()
    private val sheetInstances = mutableListOf<SheetInstance>()
    private val symbolInstances = mutableListOf<OldSymbolInstance>()

    fun read(): SchematicFile {
        reader.header(Word.KICAD_SCH)
        reader.knowBars(reader.version >= Versions.BARS_IN_SCHEMATICS)
        if (reader.version < Versions.GENERATOR_VERSION_GIVEN) reader.checkVersion()
        reader.lists(::part)
        val sheetId = id ?: Uuid.random()
        val sheet = SheetFile(sheetId, paper, titleBlock, symbols, Table.of(withKnownMembers()), aliases)
        val root = UuidPath(listOf(sheetId))
        val areSheetsBelowRoot = reader.version < Versions.PATHS_FROM_ROOT
        return SchematicFile(
            sheet,
            id != null,
            reader.version,
            page,
            files,
            netChains,
            if (areSheetsBelowRoot) sheetInstances.map { it.copy(path = root + it.path) } else sheetInstances,
            symbolInstances.map { it.copy(instance = it.instance.copy(path = root + it.instance.path)) },
            reader.warnings,
        )
    }

    private fun part(word: Word) = with(reader) {
        when (word) {
            Word.GENERATOR -> {
                anyText()
                close()
            }
            Word.HOST -> {
                text()
                if (version < Versions.ONE_PART_HOST) text()
                close()
            }
            Word.GENERATOR_VERSION -> {
                anyText()
                close()
                checkVersion()
            }
            Word.UUID -> this@SchematicFileReader.id = onlyId()
            Word.PAPER -> this@SchematicFileReader.paper = paper(SMALLEST_PAPER, LARGEST_PAPER)
            Word.PAGE ->
                if (version <
                    Versions.PAPER_NAMED
                ) {
                    this@SchematicFileReader.paper = paper(SMALLEST_PAPER, LARGEST_PAPER)
                } else {
                    skip()
                }
            Word.TITLE_BLOCK -> this@SchematicFileReader.titleBlock = titleBlock()
            Word.LIB_SYMBOLS -> lists {
                if (it != Word.SYMBOL) unexpected()
                val symbol = SymbolReader(this).read()
                symbols[symbol.id.toString()] = symbol
            }
            Word.GROUP -> items += ItemReader(this).group()
            Word.NET_CHAIN -> netChain()
            Word.SHEET_INSTANCES -> sheetInstances()
            Word.SYMBOL_INSTANCES -> symbolInstances()
            Word.BUS_ALIAS -> busAlias()
            Word.EMBEDDED_FONTS -> files = files.copy(hasFonts = onlyFlag())
            Word.EMBEDDED_FILES -> files = files.copy(files = embeddedFiles())
            else -> items += ItemReader(this).read(word) ?: unexpected()
        }
        Unit
    }

    /** The items, with the groups holding only those that are on the sheet. */
    private fun withKnownMembers(): List<SchematicItem> {
        if (items.none { it is Group }) return items
        val known = items.mapTo(HashSet()) { it.id }
        return items.map { item ->
            if (item is Group) {
                item.copy(
                    members = item.members.filterTo(linkedSetOf()) { it in known },
                )
            } else {
                item
            }
        }
    }

    private fun sheetInstances() = reader.lists { list ->
        if (list != Word.PATH) reader.unexpected()
        val path = UuidPath.parse(reader.text())
        var number = ""
        reader.lists { if (it == Word.PAGE) number = reader.onlyPage() else reader.unexpected() }
        val isRoot = path.steps.isEmpty() && reader.version >= Versions.ROOT_PAGE_BY_EMPTY_PATH
        if (isRoot) page = number else sheetInstances += SheetInstance(path, number)
    }

    private fun symbolInstances() = reader.lists { list ->
        if (list != Word.PATH) reader.unexpected()
        var instance = SymbolInstance(UuidPath.parse(reader.text()), "")
        var value = ""
        var footprint = ""
        reader.lists {
            when (it) {
                Word.REFERENCE -> instance = instance.copy(reference = reader.onlyText())
                Word.UNIT -> instance = instance.copy(unit = reader.int().also { reader.close() })
                Word.VALUE -> value = reader.tildeText().also { reader.close() }
                Word.FOOTPRINT -> footprint = reader.tildeText().also { reader.close() }
                else -> reader.unexpected()
            }
        }
        symbolInstances += OldSymbolInstance(instance, value, footprint)
    }

    private fun busAlias() {
        val name = aliasText(reader.text())
        val members = mutableListOf<String>()
        reader.open(Word.MEMBERS)
        while (reader.next() != Token.CLOSE) members += aliasText(reader.currentName())
        reader.close()
        aliases += BusAlias(name.trim(), members.map(String::trim).filter(String::isNotEmpty))
    }

    private fun aliasText(text: String) = if (reader.version < Versions.BRACED_OVERBARS_IN_ALIASES) withBracedOverbars(text) else text

    private fun netChain() {
        var chain = NetChain(reader.text())
        reader.lists {
            when (it) {
                Word.FROM -> chain = chain.copy(from = pinName())
                Word.TO -> chain = chain.copy(to = pinName())
                Word.NET_CLASS -> chain = chain.copy(netClass = reader.anyText()).also { reader.close() }
                Word.COLOR -> chain = chain.copy(color = reader.onlyColor())
                Word.NETS -> chain = chain.copy(nets = buildSet { while (reader.next() != Token.CLOSE) add(reader.currentText()) })
                else -> reader.skip()
            }
        }
        if (chain.from != null && chain.to != null) netChains += chain
    }

    private fun pinName(): NetChain.End? {
        val pin = NetChain.End(reader.anyText(), reader.anyText())
        reader.close()
        return pin.takeIf { it.reference.isNotEmpty() }
    }

    private companion object {
        const val SMALLEST_PAPER = 25.4
        const val LARGEST_PAPER = 3048.0
    }
}

/** Writes a `.kicad_sch` file, for an older KiCad without what that does not know. Only the first sheet at the top has the embedded files. */
fun writeSchematicFile(
    file: SchematicFile,
    hasEmbeddedFiles: Boolean = file.page != null,
    format: KicadFormat = KicadFormat.KICAD_11,
): ByteArray = write(file.limitedTo(format).file, hasEmbeddedFiles, format)

/** Writes a [file] that has nothing the [format] does not know. */
internal fun write(file: SchematicFile, hasEmbeddedFiles: Boolean, format: KicadFormat): ByteArray {
    val sheet = file.sheet
    val writer = SyntaxWriter()
    writer.list("kicad_sch") {
        version("eeschema", format.schematics, format)
        id(sheet.id)
        paper(sheet.paper)
        titleBlock(sheet.titleBlock)
        list("lib_symbols") { for ((name, symbol) in sheet.symbols.entries.sortedBy { it.key }) symbol(symbol, name) }
        for (alias in sheet.busAliases) {
            list("bus_alias") {
                string(alias.name)
                list("members") { alias.members.forEach { string(it) } }
            }
        }
        val items = mutableListOf<SchematicItem>()
        sheet.items.forEach { _, item -> items += item }
        for (item in items.sortedWith(compareBy({ orderOf(it) }, { it.id }))) item(item)
        for (chain in file.netChains) netChain(chain)
        file.page?.let { page ->
            list("sheet_instances") {
                list("path") {
                    string("/")
                    text("page", page)
                }
            }
        }
        if (hasEmbeddedFiles) {
            flag("embedded_fonts", file.files.hasFonts)
            embeddedFiles(file.files.files)
        }
    }
    return writer.finish()
}

internal fun SyntaxWriter.version(generator: String, version: Int, format: KicadFormat) {
    list("version") { int(version) }
    list("generator") { string(generator) }
    list("generator_version") { string(format.generator) }
}

private fun SyntaxWriter.netChain(chain: NetChain) {
    val from = chain.from ?: return
    val to = chain.to ?: return
    list("net_chain") {
        string(chain.name)
        for ((name, pin) in listOf("from" to from, "to" to to)) {
            list(name) {
                string(pin.reference)
                string(pin.number)
            }
        }
        if (chain.netClass.isNotEmpty()) text("net_class", chain.netClass)
        if (chain.color != Color.UNSPECIFIED) color(chain.color)
        if (chain.nets.isNotEmpty()) list("nets") { chain.nets.sorted().forEach { string(it) } }
    }
}
