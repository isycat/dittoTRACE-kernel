package dittotrace.board.files

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardLayers
import dittotrace.board.BoardSetup
import dittotrace.board.Footprint
import dittotrace.board.GeneratedTable
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.Nets
import dittotrace.board.Track
import dittotrace.board.Zone
import dittotrace.board.fittedTo
import dittotrace.drawing.Paper
import dittotrace.drawing.TitleBlock
import dittotrace.files.KicadFormat
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.anyId
import dittotrace.files.anyText
import dittotrace.files.embeddedFiles
import dittotrace.files.int
import dittotrace.files.knowBars
import dittotrace.files.lists
import dittotrace.files.onlyFlag
import dittotrace.files.onlyInt
import dittotrace.files.onlyLength
import dittotrace.files.onlyText
import dittotrace.files.open
import dittotrace.files.paper
import dittotrace.files.titleBlock
import dittotrace.files.unexpected
import dittotrace.model.EmbeddedFiles
import dittotrace.model.Layer
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.syntax.SyntaxError
import dittotrace.syntax.int
import kotlin.random.Random

/** What was read from a file, and what of the file could not be. */
class ReadResult<T>(val value: T, val warnings: List<String>)

/** The longest length that leaves room to add a little to it. */
private const val LONGEST = Int.MAX_VALUE - 10

private const val SMALLEST_PAPER = 10.0
private const val LARGEST_PAPER = 48_000.0

/** Reads a `.kicad_pcb` file. One that breaks its rules ends in a [dittotrace.syntax.SyntaxError]. */
fun readBoard(bytes: ByteArray): ReadResult<Board> {
    val reader = KicadReader(bytes, PLACES, LONGEST)
    lateinit var content: BoardReader
    val nets = Nets().edited {
        content = BoardReader(reader, ReadFrame(this), this)
        content.read()
    }
    return ReadResult(content.board(nets), reader.warnings)
}

/**
 * Reads a `.kicad_mod` file. Parts that have no id in it get the same ones each time. What such a file says of the library it is in
 * only counts where it [keepsLibrary].
 */
fun readFootprint(bytes: ByteArray, keepsLibrary: Boolean = false): ReadResult<Footprint> {
    val reader = KicadReader(bytes, PLACES, LONGEST, Random(bytes.contentHashCode()))
    val frame = ReadFrame(null)
    val comments = firstComments(bytes)
    var first = reader.open()
    if (first == Word.KICAD_FOOTPRINT_LIB) {
        first = reader.open()
        while (first != Word.FOOTPRINT && first != Word.MODULE) {
            if (first == Word.VERSION) reader.takeVersion() else reader.skip()
            first = reader.open()
        }
    }
    if (first != Word.FOOTPRINT && first != Word.MODULE) reader.unexpected()
    val footprint = reader.footprint(frame, comments)
    val source = if (keepsLibrary) footprint.source else footprint.source.copy(library = "")
    return ReadResult(footprint.copy(source = source, isLocked = false), reader.warnings)
}

/** The oldest version of KiCad that opens the footprint [file]. Nothing but its first words are read. */
fun footprintFormat(file: ByteArray): KicadFormat {
    val reader = KicadReader(file, PLACES, LONGEST)
    val version = try {
        if (reader.open() != Word.KICAD_FOOTPRINT_LIB) reader.anyText()
        if (reader.open() == Word.VERSION) reader.int() else 0
    } catch (_: SyntaxError) {
        0
    }
    return KicadFormat.entries.find { version <= it.footprints } ?: KicadFormat.entries.last()
}

/** The lines before the first bracket that are only for people. */
private fun firstComments(bytes: ByteArray): List<String> = buildList {
    var at = 0
    while (at < bytes.size && bytes[at] != '('.code.toByte()) {
        val end = (at until bytes.size).firstOrNull { bytes[it] == '\n'.code.toByte() } ?: bytes.size
        val line = bytes.decodeToString(at, end).trimEnd()
        if (line.startsWith("#")) add(line)
        at = end + 1
    }
}

/** Reads the version of the file, or of a part of it, which counts where it is later. */
internal fun KicadReader.takeVersion() {
    version = maxOf(version, onlyInt())
    knowBars(version >= Versions.BARS)
}

private class BoardReader(private val reader: KicadReader, private val frame: ReadFrame, private val nets: Nets.Editor) {
    private val items = Table<BoardItem>().edit()
    private val groups = mutableListOf<Group>()
    private val generators = mutableListOf<Generator>()
    private var layers = BoardLayers()
    private var setup = BoardSetup()
    private var paper = Paper(Paper.Size.A4)
    private var titleBlock = TitleBlock.NONE
    private val variables = linkedMapOf<String, String>()
    private val variants = linkedMapOf<String, String>()
    private var embedded = EmbeddedFiles.NONE
    private var hasOldTeardrops = false

    fun read() {
        reader.open(Word.KICAD_PCB)
        reader.version = Versions.UNSAID
        reader.lists { if (!mainPart(it) && !netPart(it) && !itemPart(it)) reader.unexpected() }
        addGroups()
        shareEmbeddedFiles()
    }

    /** Footprints only name the files that the board holds for all of them. */
    private fun shareEmbeddedFiles() {
        items.table().forEach { handle, item ->
            if (item !is Footprint || item.embedded.files.isEmpty()) return@forEach
            val files = item.embedded.files.mapValues { (name, file) -> embedded.files[name] ?: file }
            items[handle] = item.copy(embedded = item.embedded.copy(files = files))
        }
    }

    fun board(nets: Nets): Board {
        if (frame.unknownLayers.isNotEmpty()) {
            reader.warnings += "what is on unknown layers (${frame.unknownLayers.joinToString()}) is now on ${Layer.COMMENTS.fileName}"
            layers = layers.copy(enabled = layers.enabled + Layer.COMMENTS)
        }
        return Board(
            items.table(),
            nets,
            layers,
            setup,
            paper,
            titleBlock,
            variables,
            variants,
            embedded,
            hasOldTeardrops,
        )
    }

    private fun mainPart(word: Word): Boolean {
        when (word) {
            Word.VERSION -> {
                reader.version = 0
                reader.takeVersion()
            }
            Word.HOST, Word.GENERATOR, Word.GENERATOR_VERSION -> reader.skip()
            Word.GENERAL -> reader.openLists {
                when (it) {
                    Word.THICKNESS -> setup = setup.copy(thickness = reader.onlyLength())
                    Word.LEGACY_TEARDROPS -> hasOldTeardrops = reader.onlyFlag()
                    else -> reader.skip()
                }
            }
            Word.PAPER, Word.PAGE -> paper = reader.paper(SMALLEST_PAPER, LARGEST_PAPER)
            Word.TITLE_BLOCK -> titleBlock = reader.titleBlock()
            Word.LAYERS -> layers = reader.boardLayers(frame)
            Word.SETUP -> setup = reader.boardSetup(setup, frame)
            Word.PROPERTY -> {
                val name = reader.anyText()
                val value = reader.anyText()
                variables.getOrPut(name) { value }
                reader.close()
            }
            Word.VARIANTS -> readVariants()
            Word.EMBEDDED_FONTS -> embedded = embedded.copy(hasFonts = reader.onlyFlag())
            Word.EMBEDDED_FILES -> embedded = reader.embeddedFiles(embedded)
            else -> return false
        }
        return true
    }

    private fun readVariants() = reader.lists {
        if (it != Word.VARIANT) reader.unexpected()
        var name = ""
        var description = ""
        reader.lists { part ->
            when (part) {
                Word.NAME -> name = reader.onlyText()
                Word.DESCRIPTION -> description = reader.onlyText()
                else -> reader.unexpected()
            }
        }
        if (name.isNotEmpty()) variants[name] = description
    }

    private fun netPart(word: Word): Boolean {
        when (word) {
            Word.NET -> {
                val number = reader.int()
                val name = reader.netName(reader.anyText())
                frame.netNumbers[number] = if (number > 0) nets.named(name) else Nets.NONE
                reader.close()
            }
            // Net classes are kept in the project now.
            Word.NET_CLASS -> reader.skip()
            Word.NET_CHAINS -> reader.lists { if (it == Word.NET_CHAIN) readNetChain() else reader.skip() }
            else -> return false
        }
        return true
    }

    private fun readNetChain() {
        var name = ""
        val members = mutableListOf<Int>()
        val ends = mutableListOf<Uuid>()
        reader.openLists {
            when (it) {
                Word.NAME -> {
                    name = reader.anyText()
                    reader.close()
                }
                Word.MEMBERS -> reader.lists { part ->
                    if (part == Word.NET) members += reader.onlyNet(frame) else reader.skip()
                }
                Word.TERMINAL_PAD -> {
                    ends += reader.anyId()
                    reader.close()
                }
                else -> reader.skip()
            }
        }
        for (member in members) {
            if (member == Nets.NONE) continue
            nets[member] = nets[member].copy(chain = name, firstEnd = ends.getOrNull(0), lastEnd = ends.getOrNull(1))
        }
    }

    private fun itemPart(word: Word): Boolean {
        val item: BoardItem = when (word) {
            Word.SEGMENT, Word.ARC -> reader.track(frame) ?: return true
            Word.VIA -> reader.via(frame)
            Word.ZONE -> readZone() ?: return true
            Word.FOOTPRINT, Word.MODULE -> reader.footprint(frame).fittedTo(layers.enabled.copper)
            Word.GR_TEXT -> reader.boardText(frame)
            Word.GR_TEXT_BOX -> reader.textBox(frame)
            Word.DRILL_CHART -> reader.generatedTable(GeneratedTable.Holes(), frame)
            Word.STACKUP_TABLE -> reader.generatedTable(GeneratedTable.Stack, frame)
            Word.DRILL_MAP -> reader.drillMap(frame)
            Word.TARGET -> reader.target(frame)
            Word.POINT -> reader.referencePoint(frame)
            Word.GRID_ITEM -> reader.localGrid()
            Word.CONSTRAINT -> reader.constraint()
            Word.GROUP -> {
                groups += reader.group()
                return true
            }
            Word.GENERATED -> {
                generators += reader.generator(frame)
                return true
            }
            else -> reader.drawing(word, frame) ?: return false
        }
        items.add(item)
        return true
    }

    private fun readZone(): Zone? {
        val zone = reader.zone(frame) ?: return null
        if (zone.teardrop != null && reader.version < Versions.TEARDROPS_FOR_PADS) hasOldTeardrops = true
        return zone
    }

    private fun addGroups() {
        val inside = HashMap<Uuid, BoardItem>()
        items.table().forEach { _, item -> inside[item.id] = item }
        for (item in groups + generators) inside[item.id] = item
        // Generators are groups too, and an item is in one of both kinds.
        val all = groups + generators.map { Group(it.id, it.name, it.members) }
        val whole = resolved(all, inside.keys)
        for (group in whole.take(groups.size)) items.add(group)
        generators.forEachIndexed { i, generator ->
            val members = whole[groups.size + i].members
            // A stack is not on the layer of what it made.
            val track = if (generator.type == Generator.VIA_STACK) null else members.firstNotNullOfOrNull { inside[it] as? Track }
            items.add(generator.copy(members = members, layer = track?.layer ?: generator.layer))
        }
    }
}
