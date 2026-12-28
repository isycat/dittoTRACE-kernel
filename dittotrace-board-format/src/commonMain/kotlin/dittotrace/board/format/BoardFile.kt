package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardLayers
import dittotrace.board.Conductor
import dittotrace.board.Footprint
import dittotrace.board.Nets
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.model.LayerSet
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter

/** The files of one board. The [copper] can be worked out from the rest, and is only kept to save the time. */
class BoardFiles(val board: ByteArray, val copper: ByteArray)

/** Writes a board, whose footprints have to be on the [shelf] under the [name] of the board. */
fun writeBoardFiles(board: Board, name: String, shelf: FootprintShelf): BoardFiles {
    val writer = YamlWriter(PLACES)
    val named = emptySet<Uuid>()
    writer.text("format", "dittotrace")
    writer.line("version") { whole(1) }
    writer.text("kind", "board")
    writer.texts("layers", wordsOf(board.layers.enabled))
    if (board.hasOldTeardrops) writer.flag("old teardrops", true)
    val parts = PartWriter(board, shelf, name, named).also { it.write(writer) }
    val conductors = ConductorWriter(board, named).also { it.write(writer) }
    val areas = AreaWriter(board, named).also { it.write(writer) }
    val bytes = writer.toByteArray()
    val teardrops = board.all<Zone>().filter { it.isMade(board) }.sortedWith(FileOrder.areas(board))
    val teardropWriter = YamlWriter(PLACES).also { AreaWriter(board, named, teardrops).write(it) }
    val items = CopperItems(parts.parts, conductors.vias, areas.areas)
    val used = parts.parts.mapTo(HashSet()) { shelf.nameOf(name, it) }
    val copper = CopperWriter(board.layers.copperCount).write(shelf.sumOf(bytes, used), items, teardropWriter.toByteArray(), teardrops)
    return BoardFiles(bytes, copper)
}

/** A board that was read, and the shelf that knows its parts. */
class OpenedFile(val board: Board, val shelf: FootprintShelf, val hasCopper: Boolean, val warnings: List<String>)

/** Reads the board called [name], whose footprints are on the [shelf]. Its [copper] is left out where it is not of these files. */
fun readBoardFiles(bytes: ByteArray, name: String, shelf: FootprintShelf, copper: ByteArray? = null): OpenedFile {
    lateinit var file: BoardFile
    val nets = Nets().edited {
        file = BoardFile(this, shelf)
        file.read(YamlNode.of(bytes))
        val used = file.parts.mapTo(HashSet()) { it.second }
        file.readCopper(copper) { shelf.sumOf(bytes, used, asRead = true) }
    }
    return file.opened(nets, name)
}

private class BoardFile(private val nets: Nets.Editor, private val shelf: FootprintShelf) {
    private val ids = GivenIds()
    private var layers = LayerSet.NONE
    private var hasOldTeardrops = false
    private val conductors = ArrayList<Conductor>()
    private val conductorReader = ConductorReader(nets, ids) { conductors += it }
    private val partReader by lazy { PartReader(nets, ids, shelf, layers.copper.size) }
    private var areas = emptyList<Zone>()
    private var teardrops = emptyList<Zone>()
    private var filled: CopperItems? = null
    val parts: List<Pair<Footprint, String>> get() = partReader.parts

    fun read(node: YamlNode) = node.entries { key, entry ->
        when (key) {
            "format", "version", "kind" -> entry.text()
            "layers" -> layers = entry.layers()
            "old teardrops" -> hasOldTeardrops = entry.flag()
            "sheets" -> partReader.readSheets(entry)
            "parts" -> partReader.read(entry)
            "tracks" -> conductorReader.read(entry)
            "areas" -> areas = AreaReader(nets, ids).read(entry)
            else -> entry.unknown(key)
        }
    }

    fun readCopper(bytes: ByteArray?, sum: () -> Uuid) {
        val reader = CopperReader(bytes ?: return)
        if (!reader.isFor(sum())) return
        val items = CopperItems(parts.map { it.first }, conductorReader.vias, areas)
        val (all, made) = reader.read(items) { text ->
            var areas = emptyList<Zone>()
            YamlNode.of(text).entries { _, node -> areas = AreaReader(nets, ids).read(node) }
            areas
        }
        filled = all
        teardrops = made
    }

    fun opened(nets: Nets, name: String): OpenedFile {
        val all = filled ?: CopperItems(parts.map { it.first }, conductorReader.vias, areas)
        val items = Table<BoardItem>().edit()
        for (part in all.parts) items.add(part)
        var via = 0
        for (item in conductors) items.add(if (item is Via) all.vias[via++] else item)
        for (area in all.areas + teardrops) items.add(area)
        val named = all.parts.mapIndexed { i, part -> part to parts[i].second }
        return OpenedFile(
            Board(items.table(), nets, BoardLayers(enabled = layers), hasOldTeardrops = hasOldTeardrops),
            shelf.withParts(name, named, layers.copper.size),
            filled != null,
            conductorReader.repeated.map { "The tracks of the net $it were in two places, and are together now" },
        )
    }
}
