package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.files.readFootprint
import dittotrace.board.files.writeFootprint
import dittotrace.drawing.StyledText
import dittotrace.model.NATURAL_ORDER
import dittotrace.model.Uuid
import dittotrace.packing.murmurHash

/** One footprint file of a project: what its parts have in common, and where their references and values usually stand. */
internal class FootprintFile(private val plain: Footprint, val fields: Map<String, FootprintField>, private val read: ByteArray? = null) {
    /** The footprint with an id for all that is in it, from which those of each part are made. */
    val contents: Footprint = plain.withContentIds()

    /** The pads by their numbers, each number with the places of its pads in the list. */
    val padsByNumber: Map<String, IntArray> = this.contents.pads.indices.groupBy { this.contents.pads[it].number }
        .mapValues { it.value.toIntArray() }

    /** What is the same for two files that only differ in where the reference and the value stand. */
    val sameness: String by lazy { writeFootprint(plain).decodeToString() }

    private val bytes by lazy { writeFootprint(plain.copy(fields = fields.values.toList())) }

    fun toByteArray(): ByteArray = bytes

    /** The bytes that this was read from, which are other ones where another program wrote them. */
    fun asRead(): ByteArray = read ?: bytes

    /** This file where it takes the place of [other], whose usual places for texts stay. */
    fun after(other: FootprintFile?): FootprintFile = when {
        other == null -> this
        other.sameness == sameness -> other
        else -> FootprintFile(plain, other.fields)
    }

    companion object {
        /** The file that [part], seen from the front, would have. */
        fun of(part: Footprint, contents: Footprint, read: ByteArray? = null): FootprintFile {
            val fields = USUAL_FIELDS.mapNotNull { name -> part.field(name)?.let { name to it.usual(contents) } }
            return FootprintFile(contents, fields.toMap(), read)
        }

        private fun FootprintField.usual(contents: Footprint): FootprintField {
            val text = if (name == FootprintField.REFERENCE) "REF**" else contents.source.name
            val own = this.text
            return copy(text = BoardText(Uuid.NIL, StyledText(text, own.content.format), own.at, own.layer, own.isKnockout))
        }

        fun read(bytes: ByteArray): FootprintFile {
            val footprint = readFootprint(bytes, keepsLibrary = true).value
            return of(footprint, footprint.contents(), bytes)
        }
    }
}

/**
 * The footprint files of a project. They are named after what is in them when they are first made, and then keep that name: a footprint
 * that changes for all its parts changes in its file, and one that changes for some gets a file of its own. Boards are told apart by name.
 */
class FootprintShelf private constructor(private val files: Map<String, FootprintFile>, private val known: Map<PartKey, List<Known>>) {
    constructor() : this(emptyMap(), emptyMap())

    private data class PartKey(val board: String, val part: Uuid)

    /** The part as it was last seen, how many copper layers its board had, and the name of its file. */
    private class Known(val part: Footprint, val copperLayers: Int, val name: String) {
        /** Whether nothing of [other] that is in the file is different. */
        fun isSame(other: Footprint, copperLayers: Int) = this.copperLayers == copperLayers && part.layer == other.layer &&
            part.pads === other.pads && part.drawings === other.drawings && part.shared == other.shared

        /** What is in the file beside pads and drawings. */
        private val Footprint.shared: List<Any?> get() = listOf(
            source, points, zones, groups, constraints, description, keywords, height, mounting, attributes - PART_ATTRIBUTES,
            stackup, privateLayers, netTies, sameNumbersAreJoined, jumpers, embedded, models,
        )
    }

    internal fun find(name: String): FootprintFile? = files[name]

    /** The name of the file that [part] is of, which has to be on a [board] that [updated] was given. */
    internal fun nameOf(board: String, part: Footprint): String = known.getValue(PartKey(board, part.id)).of(part).name

    /** The sum of the file of a [board] and the footprint files [used] by it, as they will be written or as they were read. */
    internal fun sumOf(board: ByteArray, used: Set<String>, asRead: Boolean = false): Uuid =
        sumOf(listOf(board) + used.sorted().map { files.getValue(it) }.map { if (asRead) it.asRead() else it.toByteArray() })

    /** The names of all files, with what is in them. */
    fun toByteArrays(): Map<String, ByteArray> = files.keys.sorted().associateWith { files.getValue(it).toByteArray() }

    /** The shelf that knows the parts of a [board] that was just read, each with the name of its file. */
    internal fun withParts(board: String, parts: List<Pair<Footprint, String>>, copperLayers: Int): FootprintShelf =
        FootprintShelf(files, known + parts.groupBy({ PartKey(board, it.first.id) }) { (part, name) -> Known(part, copperLayers, name) })

    /** What is known of [part]: old files can have several parts of one id. */
    private fun List<Known>.of(part: Footprint): Known = find { it.part === part } ?: first()

    /** The shelf with just the files that the parts of [boards] need. */
    fun updated(boards: Map<String, Board>): FootprintShelf = Update(boards).shelf()

    private class Wanted(val key: PartKey, val part: Footprint, val copperLayers: Int, val before: String?, val file: FootprintFile)

    private inner class Update(private val boards: Map<String, Board>) {
        private val byContents = HashMap<Footprint, FootprintFile>()
        private val bySameness = HashMap<String, FootprintFile>()

        fun shelf(): FootprintShelf {
            val names = HashMap<FootprintFile, String>()
            for (name in files.keys.sorted()) {
                val file = files.getValue(name)
                names.getOrPut(bySameness.getOrPut(file.sameness) { file }) { name }
            }
            val parts = boards.flatMap { (name, board) -> board.all<Footprint>().map { wanted(name, it, board.layers.copperCount) } }
                .sortedWith(compareBy(NATURAL_ORDER) { it.part.reference })
            val used = parts.mapNotNullTo(HashSet()) { names[it.file] }
            for (part in parts) {
                if (part.file in names) continue
                // The file it had is still its own where nobody else needs that as it was.
                val name = part.before?.takeIf { it in files && it !in used } ?: freeName(part.file, used)
                names[part.file] = name
                used += name
            }
            return FootprintShelf(
                parts.associate { names.getValue(it.file) to it.file }.mapValues { (name, file) -> file.after(files[name]) },
                parts.groupBy({ it.key }) { Known(it.part, it.copperLayers, names.getValue(it.file)) },
            )
        }

        private fun wanted(board: String, part: Footprint, copperLayers: Int): Wanted {
            val key = PartKey(board, part.id)
            val before = known[key]?.of(part)
            val old = before?.takeIf { it.isSame(part, copperLayers) }?.let { files[it.name] }
            val file = if (old != null) bySameness.getValue(old.sameness) else fileOf(part.fromFront(copperLayers))
            return Wanted(key, part, copperLayers, before?.name, file)
        }

        private fun fileOf(part: Footprint): FootprintFile = part.contents().let { contents ->
            byContents.getOrPut(contents) { FootprintFile.of(part, contents).let { file -> bySameness.getOrPut(file.sameness) { file } } }
        }

        /** A name with as much of the sum of what is in the [file] as no other name has. */
        private fun freeName(file: FootprintFile, used: Set<String>): String {
            val name = slugOf(file.contents.source.name).take(LONGEST_NAME).trimEnd('-').ifEmpty { "part" }
            val sum = murmurHash(file.sameness.encodeToByteArray(), 0).lowercase()
            return (SHORTEST_SUM..sum.length).map { "${name}_${sum.take(it)}" }.first { it !in used && it !in files }
        }
    }

    companion object {
        private const val LONGEST_NAME = 48
        private const val SHORTEST_SUM = 4

        /** The shelf of a project with these [files], by their names. */
        fun of(files: Map<String, ByteArray>): FootprintShelf = FootprintShelf(files.mapValues { FootprintFile.read(it.value) }, emptyMap())
    }
}

/** [text] in small letters and digits, with a dash for each run of anything else, so that it is a safe name for a file anywhere. */
internal fun slugOf(text: String): String = buildString {
    for (c in text.lowercase()) {
        if (c in 'a'..'z' || c in '0'..'9') {
            append(c)
        } else if (isNotEmpty() && last() != '-') {
            append('-')
        }
    }
}.trim('-')
