package dittotrace.schematic.format

import dittotrace.drawing.Paper
import dittotrace.drawing.TitleBlock
import dittotrace.drawing.format.Entries
import dittotrace.drawing.format.FileHead
import dittotrace.drawing.format.FileOrder
import dittotrace.drawing.format.FileShelf
import dittotrace.drawing.format.GivenIds
import dittotrace.drawing.format.IdMixer
import dittotrace.drawing.format.notes
import dittotrace.drawing.format.paper
import dittotrace.drawing.format.titleBlock
import dittotrace.model.LibraryId
import dittotrace.model.NATURAL_ORDER
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.BusAlias
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Group
import dittotrace.schematic.Label
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.Line
import dittotrace.schematic.Picture
import dittotrace.schematic.RuleArea
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SchematicSettings
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.TopSheet
import dittotrace.schematic.mapItems
import dittotrace.yaml.YamlError
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag
import dittotrace.yaml.id

private const val BUS_NAMES = "bus names"

/** The files that all sheets of a project have in common: those of the symbols in [symbols], and the [files] that boards and sheets name. */
class SheetShelves(val symbols: SymbolShelf = SymbolShelf(), val files: FileShelf = FileShelf()) {
    /** The shelves with all that the [schematic] needs. */
    fun updated(schematic: Schematic): SheetShelves {
        val pictures = schematic.files.values.flatMap { sheet -> sheet.items.items.filterIsInstance<Picture>().map { it.content } }
        return SheetShelves(symbols.updated(schematic), files.with(pictures, schematic.embedded.files.values))
    }
}

/**
 * Writes the sheet in the file at [path] of a [schematic], for which the [shelves] were updated. The items with the ids [named] keep
 * them. Of symbols and sheets it says only what they are in this project, and not in others that KiCad's files can tell of too.
 */
fun writeSheetFile(schematic: Schematic, path: String, shelves: SheetShelves, named: Set<Uuid> = emptySet()): ByteArray =
    SheetWriter(schematic, path, shelves, named).toByteArray()

private class SheetWriter(private val schematic: Schematic, private val path: String, private val shelves: SheetShelves, more: Set<Uuid>) {
    private val sheet = schematic.files.getValue(path)
    private val items = ArrayList<SchematicItem>().also { all -> sheet.items.forEach { _, item -> all += item } }
    private val named = items.filterIsInstance<Group>().flatMapTo(HashSet(more)) { it.members }

    /** The places that the file is shown at, that which speaks for it first. */
    private val places = schematic.hierarchy.let { all ->
        listOfNotNull(all.first(path)?.path) + all.showing(path).map { it.path }.filter { it != all.first(path)?.path }.sorted()
    }

    fun toByteArray(): ByteArray {
        val writer = YamlWriter(PLACES)
        FileHead.write(writer, "sheet")
        writer.line("id") { id(sheet.id) }
        writer.paper(sheet.paper)
        writer.titleBlock(sheet.titleBlock)
        writer.section(BUS_NAMES) {
            for (alias in sheet.busAliases.sortedBy { it.name }) texts(alias.name, alias.members, isKeptEmpty = true)
        }
        writer.sheets()
        writer.symbols()
        WireWriter(items, named).write(writer)
        writer.labels(items.filterIsInstance<Label>(), named)
        val drawings = DrawingWriter(named, shelves.files)
        drawings.areas(writer, items.filterIsInstance<RuleArea>()) { area ->
            places.map { place ->
                Showing(place, variants = area.instances.find { it.path == place }?.variants.orEmpty().differing(area.attributes))
            }
        }
        drawings.write(writer, items)
        writer.groups()
        return writer.toByteArray()
    }

    private fun YamlWriter.sheets() {
        val sheets = items.filterIsInstance<Sheet>().sortedWith(
            compareBy<Sheet, String>(NATURAL_ORDER) {
                it.name
            }.thenBy { it.at }.thenBy { it.id },
        )
        list("sheets", sheets) { sheet ->
            val showings = places.map { place ->
                val instance = sheet.instance(place)
                Showing(place, instance?.page.orEmpty(), variants = instance?.variants.orEmpty().differing(sheet.attributes))
            }
            item { sheet(sheet, schematic.settings.inProject(schematic.settings.pathOf(sheet.fileName, path)), showings, named) }
        }
    }

    private fun showings(symbol: Symbol): List<Showing> {
        val spare = symbol.instances.firstOrNull()
        return places.map { place ->
            val it = symbol.instance(place) ?: spare
            Showing(
                place,
                it?.reference ?: symbol.field(FieldKind.REFERENCE)?.text.orEmpty(),
                it?.unit ?: symbol.unit,
                it?.lacksSuffix ?: false,
                it?.variants.orEmpty().differing(symbol.attributes),
            )
        }
    }

    private fun YamlWriter.symbols() {
        val symbols = items.filterIsInstance<Symbol>().map { it to showings(it) }.sortedWith(
            compareBy<Pair<Symbol, List<Showing>>, String>(NATURAL_ORDER) { it.second.firstOrNull()?.name.orEmpty() }
                .thenBy { it.second.firstOrNull()?.unit }.thenBy { it.first.at }.thenBy { it.first.id },
        )
        list("symbols", symbols) { (symbol, showings) ->
            item { symbol(symbol, sheet.librarySymbol(symbol), shelves.symbols.nameOf(path, symbol), showings) }
        }
    }

    private fun YamlWriter.groups() {
        val known = items.mapTo(HashSet()) { it.id }
        fun YamlWriter.group(group: Group, named: Set<Uuid>) {
            text("group", group.name)
            if (group.id in named) line("id") { id(group.id) }
            if (group.isLocked) flag("locked", true)
            group.source?.let { text("block", it.toString()) }
            texts("members", group.members.filter { it in known }.sorted().map { it.toString() })
            notes(group.properties)
        }
        val order = FileOrder<Group>(compareBy { it.name }) { group ->
            YamlWriter(PLACES).also { it.item { group(group, emptySet()) } }.toByteArray()
        }
        list("groups", order.sorted(items.filterIsInstance<Group>().filter { group -> group.members.any { it in known } })) {
            item { group(it, named) }
        }
    }
}

/** The [path] of a file from the folder of the project. */
private fun SchematicSettings.inProject(path: String): String =
    if (folder.isNotEmpty() && path.startsWith("$folder/")) path.drop(folder.length + 1) else path

/** The way from a file in the folder [base] to that at [path]. */
private fun wayTo(base: String, path: String): String {
    val from = base.split('/').filter { it.isNotEmpty() }
    val to = path.split('/')
    val shared = from.zip(to.dropLast(1)).takeWhile { (a, b) -> a == b }.size
    return (List(from.size - shared) { ".." } + to.drop(shared)).joinToString("/")
}

/** A sheet with the [id] that another one shows, and the path of its [file]. */
class ShownSheet(val id: Uuid, val file: String)

/** What the [sheet] in a file shows, which is found without reading all of it. */
fun sheetsShownBy(sheet: ByteArray): List<ShownSheet> {
    val shown = ArrayList<ShownSheet>()
    YamlNode.of(sheet, PLACES).entries { key, sheets ->
        if (key != "sheets") return@entries
        sheets.items { item ->
            var id: Uuid? = null
            var file: String? = null
            item.entries { word, node ->
                if (word == "id") {
                    id = node.line().id()
                } else if (word == "file") {
                    file = node.text()
                }
            }
            shown += ShownSheet(id ?: item.fail("The sheet has no id"), file ?: item.fail("The sheet has no file"))
        }
    }
    return shown
}

/** What a sheet in the file at [path] calls the one at [file], both from the folder of the project. */
fun fileText(path: String, file: String): String = if (file.startsWith("/")) file else wayTo(path.substringBeforeLast('/', ""), file)

/** The id of the [sheet] in a file. */
fun sheetId(sheet: ByteArray): Uuid = Entries(YamlNode.of(sheet, PLACES)).need("id").line().id()

/** The sheets of a schematic that were read, and the shelves that know what is on them. */
class OpenedSheets(val schematic: Schematic, val shelves: SheetShelves)

/**
 * Reads the [sheets] of a schematic, which are given by their paths, and have the sheets [tops] at the top. Their symbols and pictures
 * are on the [shelves].
 */
fun readSheetFiles(sheets: Map<String, ByteArray>, tops: List<TopSheet>, settings: SchematicSettings, shelves: SheetShelves): OpenedSheets {
    val readers = sheets.mapValues { (path, bytes) ->
        try {
            SheetReader(path, settings, shelves).also { it.read(YamlNode.of(bytes, PLACES)) }
        } catch (error: YamlError) {
            throw YamlError(error.reason, error.line, path)
        }
    }
    val plain = Schematic(readers.mapValues { it.value.sheet() }, tops, settings)
    val symbols = HashMap<SymbolShelf.Key, SymbolShelf.Known>().also { all -> readers.values.forEach { all += it.used } }
    return OpenedSheets(plain.withPlaces(), SheetShelves(shelves.symbols.with(symbols), shelves.files))
}

/** This with what its items say of any place said of each of the places that there are. */
private fun Schematic.withPlaces(): Schematic = withFiles(
    files.mapValues { (path, sheet) ->
        val first = hierarchy.first(path)?.path
        val paths = hierarchy.showing(path).map { it.path }
        sheet.mapItems { item ->
            when (item) {
                is Symbol -> item.at(paths, settings.project)
                is Sheet -> item.at(paths, first, settings.project)
                is RuleArea -> item.at(paths, settings.project)
                else -> item
            }
        }
    },
)

private fun Symbol.at(paths: List<UuidPath>, project: String): Symbol =
    copy(instances = instances.at(paths, { it.path }) { said, path -> said.copy(path = path) }.map { it.copy(project = project) })

private fun RuleArea.at(paths: List<UuidPath>, project: String): RuleArea {
    val all = instances.at(paths, { it.path }) { said, path -> said.copy(path = path) }
    return copy(instances = all.filter { it.variants.isNotEmpty() }.map { it.copy(project = project) })
}

/** Only one of the places, the [first], can have the page that is said of any. */
private fun Sheet.at(paths: List<UuidPath>, first: UuidPath?, project: String): Sheet {
    val all = instances.at(paths, { it.path }) { said, path -> said.copy(path = path, page = if (path == first) said.page else "") }
    return copy(instances = all.map { it.copy(project = project) })
}

private class SheetReader(private val path: String, private val settings: SchematicSettings, private val shelves: SheetShelves) {
    private val ids = GivenIds()
    private var id: Uuid? = null
    private var paper = Paper(Paper.Size.A4)
    private var titleBlock = TitleBlock.NONE
    private var aliases = emptyList<BusAlias>()
    private val symbols = LinkedHashMap<String, LibrarySymbol>()
    private val names = HashMap<Pair<String, LibraryId>, String>()
    private val items = ArrayList<SchematicItem>()

    /** The library symbols that the sheet uses, and the names of their files. */
    val used = HashMap<SymbolShelf.Key, SymbolShelf.Known>()

    fun sheet(): SheetFile = SheetFile(checkNotNull(id), paper, titleBlock, symbols, Table.of(items), aliases)

    fun read(node: YamlNode) {
        val entries = Entries(node)
        for (key in listOf("format", "version", "kind")) FileHead.read(key, entries.need(key), "sheet")
        val id = entries.need("id").line().id().also { id = it }
        entries.take("paper")?.let { paper = it.paper() }
        entries.take("title block")?.let { titleBlock = it.titleBlock() }
        entries.take(BUS_NAMES)?.let { names -> aliases = names.map { it.texts() }.map { (name, members) -> BusAlias(name, members) } }
        entries.take("sheets")?.items {
            items +=
                it.sheet(ids) { file -> fileText(settings.inProject(path), file) }.also { sheet -> ids.unique(sheet.id) }
        }
        entries.take("symbols")?.items { items += named(it.symbol { file -> shelves.symbols.find(file)?.symbol }) }
        val wires = WireReader(id, ids) { items += it }
        entries.take(WIRES)?.let { wires.lines(it, Line.Kind.WIRE) }
        entries.take(BUSES)?.let { wires.lines(it, Line.Kind.BUS) }
        entries.take(BUS_ENTRIES)?.let(wires::busEntries)
        entries.take(JUNCTIONS)?.let(wires::junctions)
        entries.take(NO_CONNECTS)?.let(wires::noConnects)
        for ((key, kind) in LABELS) entries.take(key)?.items { items += it.label(kind, id, ids) }
        val drawings = DrawingReader(id, ids, shelves.files)
        entries.take("rule areas")?.items { items += drawings.area(it) }
        entries.take("drawings")?.items { items += drawings.drawing(it) }
        entries.take("groups")?.items { items += group(it, id) }
        entries.finish()
    }

    /** The symbol that was [read], with a name of its own for its library symbol where another of the same name is here already. */
    private fun named(read: ReadSymbol): Symbol {
        val source = read.symbol.source
        val file = read.file ?: return read.symbol
        val library = checkNotNull(shelves.symbols.find(file)).symbol
        val plain = source.toString()
        val name = names.getOrPut(file to source) {
            (sequenceOf(plain) + generateSequence(1) { it + 1 }.map { "${source.name}_$it" }).first { it !in symbols }.also {
                symbols[it] = library.copy(id = if (it == plain) source else LibraryId("", it))
            }
        }
        val symbol = if (name == plain) read.symbol else read.symbol.copy(localName = name)
        used[SymbolShelf.keyOf(path, symbol)] = SymbolShelf.Known(symbols.getValue(name), file)
        ids.unique(symbol.id)
        return symbol
    }

    private fun group(node: YamlNode, sheet: Uuid): Group {
        val entries = Entries(node)
        val name = entries.need("group").text()
        val given = entries.take("id")?.line()?.id()
        val members = entries.need("members").let { list ->
            list.texts().map { Uuid.parse(it) ?: list.fail("'$it' is no id of an item") }
        }
        val source = entries.take("block")
        val id = given ?: members.sorted().fold(IdMixer(IdMixer.Kind.GROUP).add(sheet).add(name)) { mixer, id -> mixer.add(id) }.id()
        return Group(
            ids.unique(id),
            name,
            members.toSet(),
            source?.let { LibraryId.parse(it.text()) ?: it.fail("This is no name of a block in a library") },
            entries.flag("locked"),
            entries.notes(),
        ).also { entries.finish() }
    }
}
