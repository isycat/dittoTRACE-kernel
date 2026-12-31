package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardPicture
import dittotrace.board.ChangesWhatWasTaken
import dittotrace.board.Conductor
import dittotrace.board.Footprint
import dittotrace.board.Nets
import dittotrace.board.Taken
import dittotrace.board.TakenPart
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.rules.Exclusion
import dittotrace.drawing.format.FileHead
import dittotrace.drawing.format.FileShelf
import dittotrace.drawing.format.GivenIds
import dittotrace.files.Json
import dittotrace.model.EmbeddedFile
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.settings.format.BoardSettings
import dittotrace.settings.format.frozenSettings
import dittotrace.settings.format.hasEqualLengths
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter

/** The files of one board. The [copper] can be worked out from the rest, and is only kept to save the time. */
class BoardFiles(val board: ByteArray, val copper: ByteArray)

/**
 * What all boards of a project have in common: the files of its [footprints], the [files] that boards and sheets name, and what the files
 * of its [sheets] are called, by the ways to these. Boards say only what the files of other sheets are called.
 */
class BoardShelves(
    val footprints: FootprintShelf = FootprintShelf(),
    val files: FileShelf = FileShelf(),
    val sheets: Map<UuidPath, String> = emptyMap(),
) {
    /** The shelves with all that the [boards] need, and the footprints [kept] for others. */
    fun updated(boards: Map<String, Board>, kept: Set<String> = emptySet()): BoardShelves {
        val pictures = boards.values.flatMap { board -> board.all<BoardPicture>().map { it.image } }
        val embedded = boards.values.flatMap { HeadWriter.ownFiles(it).files.values }
        return BoardShelves(footprints.updated(boards, kept), files.with(pictures, embedded), sheets)
    }
}

/** All that the file of a board says: the [board] itself, what is set for it, and which of its faults are [accepted]. */
class BoardContents(
    val board: Board,
    val settings: BoardSettings = BoardSettings(),
    val accepted: List<Exclusion> = emptyList(),
    /** What a locked board has kept of the settings that boards share; null for one that is not locked. */
    val frozen: Json.Object? = null,
)

/**
 * Writes a board, for which the [shelves] were updated with it under this [name]. [shared] is what its project says that its copper
 * follows from.
 */
fun writeBoardFiles(contents: BoardContents, name: String, shelves: BoardShelves, shared: ByteArray = NOTHING): BoardFiles {
    val board = contents.board
    val shelf = shelves.footprints
    val writer = YamlWriter(PLACES)
    val own = board.nets.table.items.filter { it.isOwn }.map { it.name }.sorted()
    val changes = OwnChanges(board)
    val version = when {
        contents.settings.hasEqualLengths -> EQUAL_LENGTHS_VERSION
        own.isEmpty() && changes.isEmpty -> 1
        else -> OWN_NETS_VERSION
    }
    FileHead.write(writer, "board", version)
    val names = ItemNames(board, shelf, name, contents.accepted.flatMapTo(HashSet()) { it.items })
    HeadWriter(board, shelves.files).write(writer)
    SETTINGS.write(writer, contents.settings)
    contents.frozen?.let(writer::frozen)
    writer.texts(OWN_NETS, own)
    changes.write(writer)
    val parts = PartWriter(board, shelves, name, names.named, changes).also { it.write(writer) }
    val conductors = ConductorWriter(board, names.named).also { it.write(writer) }
    val areas = AreaWriter(board, names.named).also { it.write(writer) }
    val drawings = DrawingWriter(board, names.named, shelves.files).also { it.write(writer) }
    GroupWriter(board, names).write(writer)
    writer.accepted(contents.accepted, board, names)
    val bytes = writer.toByteArray()
    val teardrops = BoardOrder.areas(board).sorted(board.all<Zone>().filter { it.isMade(board) })
    val teardropWriter = YamlWriter(PLACES).also { AreaWriter(board, names.named, teardrops).write(it) }
    val items = CopperItems(parts.parts, conductors.vias, areas.areas, drawings.drawings)
    val used = parts.parts.mapTo(HashSet()) { shelf.nameOf(name, it) }
    val copper = CopperWriter(
        board.layers.copperCount,
    ).write(shelf.sumOf(bytes, used, contents.othersFor(shared)), items, teardropWriter.toByteArray(), teardrops)
    return BoardFiles(bytes, copper)
}

/** A board that was read, and the shelves that know what is on it. */
class OpenedFile(val contents: BoardContents, val shelves: BoardShelves, val hasCopper: Boolean, val warnings: List<String>) {
    val board: Board get() = contents.board
}

/** The version of the code that fills areas. Copper that another one has filled is worked out anew, but for that of locked boards. */
private const val FILLING_VERSION = "filled by 1"
private val NOTHING = ByteArray(0)

/** What the copper of a board follows from beside its own files. For a locked one, these say all of it. */
private fun BoardContents.othersFor(shared: ByteArray) = othersFor(shared, frozen != null)

private fun othersFor(shared: ByteArray, isLocked: Boolean): List<ByteArray> =
    if (isLocked) emptyList() else listOf(shared, FILLING_VERSION.encodeToByteArray())

/**
 * Reads the board called [name], whose footprints and files are on the [shelves]. Its [copper] is left out where it does not follow from
 * these files and what is [shared] in the project.
 */
fun readBoardFiles(
    bytes: ByteArray,
    name: String,
    shelves: BoardShelves,
    copper: ByteArray? = null,
    shared: ByteArray = NOTHING,
): OpenedFile {
    lateinit var file: BoardFile
    val nets = Nets().edited {
        file = BoardFile(this, shelves)
        file.read(YamlNode.of(bytes, PLACES))
        val used = file.parts.mapTo(HashSet()) { it.second }
        file.readCopper(copper) { shelves.footprints.sumOf(bytes, used, othersFor(shared, file.isLocked)) }
        file.readGroups()
    }
    return file.opened(nets, name)
}

private const val FROZEN = "frozen"
private const val OWN_NETS = "own nets"

/** The version of the format that has nets which are the board's own, and says what was changed on the board. */
private const val OWN_NETS_VERSION = 2L

/** The version of the format whose net classes say how equally long their nets are. */
private const val EQUAL_LENGTHS_VERSION = 3L

/** Writes what a locked board has kept. An empty list says that this is nothing but usual values, as the board is locked all the same. */
private fun YamlWriter.frozen(settings: Json.Object) {
    val before = size
    frozenSettings(FROZEN, settings)
    if (size == before) texts(FROZEN, emptyList(), isKeptEmpty = true)
}

private class BoardFile(private val nets: Nets.Editor, private val shelves: BoardShelves) {
    private val ids = GivenIds()
    private val head = HeadReader(shelves.files)
    private val settings = SETTINGS.reader()
    private var frozen: Json.Object? = null
    private var accepted = emptyList<Exclusion>()
    private val conductors = ArrayList<Conductor>()
    private val conductorReader = ConductorReader(nets, ids) { conductors += it }
    private val partReader by lazy { PartReader(nets, ids, shelves, head.layers.copperCount) }
    private val drawingReader = DrawingReader(nets, ids, shelves.files)
    private var areas = emptyList<Zone>()
    private var teardrops = emptyList<Zone>()
    private var filled: CopperItems? = null
    private val aboutOthers = LinkedHashMap<String, YamlNode>()
    private val groups = ArrayList<BoardItem>()
    private var removed = emptyMap<UuidPath, String>()
    private var isKnown = true
    val parts: List<Pair<Footprint, String>> get() = partReader.parts
    val isLocked: Boolean get() = frozen != null

    fun read(node: YamlNode) = node.entries { key, entry ->
        when (key) {
            "sheets" -> partReader.readSheets(entry)
            "parts" -> partReader.read(entry)
            "tracks" -> conductorReader.read(entry)
            "areas" -> areas = AreaReader(nets, ids).read(entry)
            "drawings" -> drawingReader.read(entry)
            "grids" -> drawingReader.readGrids(entry)
            "groups", "generated", "constraints", "chains", ACCEPTED -> aboutOthers[key] = entry
            OWN_NETS -> for (name in entry.texts()) nets.named(name).let { nets[it] = nets[it].copy(isOwn = true) }
            REMOVED_HERE -> removed = entry.removedHere { it.path() }
            NEVER_MATCHED -> isKnown = !entry.flag()
            FROZEN -> frozen = if (entry.isList) Json.Object(emptyMap()) else entry.frozenSettings()
            else -> if (!head.read(key, entry) && !settings.read(key, entry)) entry.unknown(key)
        }
    }

    private fun unfilled() = CopperItems(parts.map { it.first }, conductorReader.vias, areas, drawingReader.drawings)

    fun readCopper(bytes: ByteArray?, sum: () -> Uuid) {
        val reader = CopperReader(bytes ?: return)
        if (!reader.isFor(sum())) return
        val (all, made) = reader.read(unfilled()) { text ->
            var areas = emptyList<Zone>()
            YamlNode.of(text, PLACES).entries { _, node -> areas = AreaReader(nets, ids).read(node) }
            areas
        }
        filled = all
        teardrops = made
    }

    /** Reads what names other items, which are all there by now. */
    fun readGroups() {
        val items = NamedItems(parts.map { it.first })
        val reader = GroupReader(nets, ids, items)
        for ((key, entry) in aboutOthers) {
            when (key) {
                "groups" -> groups += reader.groups(entry)
                "generated" -> groups += reader.generated(entry)
                "constraints" -> groups += reader.constraints(entry)
                ACCEPTED -> accepted = entry.accepted(items)
                else -> reader.chains(entry)
            }
        }
    }

    /** Nets that have tracks but no pad, as after a merge where one side has renamed a net and the other has laid tracks on it. */
    private fun withoutPads(nets: Nets): List<String> {
        val ofPads = parts.flatMapTo(HashSet()) { (part, _) -> part.pads.map { it.net } } - Nets.NONE
        val ofTracks = if (ofPads.isEmpty()) emptySet() else conductors.mapTo(LinkedHashSet()) { it.net } - Nets.NONE
        return (ofTracks - ofPads).map { "The net ${nets.name(it)} has tracks, but no pad is on it" }
    }

    @OptIn(ChangesWhatWasTaken::class)
    fun opened(nets: Nets, name: String): OpenedFile {
        val all = filled ?: unfilled()
        val embedded = HashMap<String, EmbeddedFile>()
        for (part in all.parts) embedded += part.embedded.files
        val plain = head.board()
        val board = plain.copy(nets = nets, embedded = plain.embedded.copy(files = embedded + plain.embedded.files)).edited {
            for (part in all.parts) add(part)
            var via = 0
            for (item in conductors) add(if (item is Via) all.vias[via++] else item)
            for (item in all.areas + teardrops + all.drawings + drawingReader.points + groups) add(item)
        }
        val changed = all.parts.mapNotNull { part -> partReader.was[part.id]?.let { part.id to it.was(TakenPart.of(part, nets)) } }.toMap()
        val taken = Taken(all.parts.associateBy { it.id }, nets, changed, removed, isKnown)
        val named = all.parts.mapIndexed { i, part -> part to parts[i].second }
        return OpenedFile(
            BoardContents(board.withTaken(taken), settings.settings(), accepted, frozen),
            BoardShelves(shelves.footprints.withParts(name, named, head.layers.copperCount), shelves.files, shelves.sheets),
            filled != null,
            conductorReader.repeated.map {
                "The tracks of ${if (it.isEmpty()) "no net" else "the net $it"} were in two places, and are together now"
            } +
                withoutPads(nets),
        )
    }
}
