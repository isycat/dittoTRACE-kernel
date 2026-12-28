package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.files.readFootprint
import dittotrace.board.files.writeFootprint
import dittotrace.drawing.StyledText
import dittotrace.drawing.format.partFileName
import dittotrace.drawing.format.readPartFile
import dittotrace.geometry.Angle
import dittotrace.model.Uuid
import dittotrace.yaml.YamlNode

/** One footprint file of a project: what its parts have in common, and where their fields usually stand. */
internal class FootprintFile(private val plain: Footprint, first: List<FootprintField>, private val read: ByteArray? = null) {
    /** How many parts have each field as it is there. */
    private val votes = LinkedHashMap<String, LinkedHashMap<FootprintField, Int>>().also { all ->
        for (field in first) all[field.name] = linkedMapOf(field to 1)
    }

    /** The fields as most parts had them when the file was made. */
    private val fields: Map<String, FootprintField> by lazy {
        votes.mapValues { (_, count) -> count.entries.maxBy { it.value }.key }
    }

    /** The footprint with an id for all that is in it, from which those of each part are made. */
    val contents: Footprint = plain.withContentIds()

    /** The pads by their numbers, each number with the places of its pads in the list. */
    val padsByNumber: Map<String, IntArray> = this.contents.pads.indices.groupBy { this.contents.pads[it].number }
        .mapValues { it.value.toIntArray() }

    /** What is the same for two files that only differ in where the reference and the value stand. */
    val sameness by lazy { writeFootprint(plain, keepsLibrary = true) }

    private val bytes by lazy { read ?: writeFootprint(plain.copy(fields = fields.values.toList()), keepsLibrary = true) }

    /** What two files that are the same agree in, and few others do. */
    val features: List<Any> =
        with(plain) { listOf(source, layer, pads.size, drawings.size, zones.size, models.size, pads.sumOf { it.at.packed }) }

    fun isSame(other: FootprintFile): Boolean = this === other || (features == other.features && sameness.contentEquals(other.sameness))

    /** The file as it is written. One that was read stays as it was, whichever program wrote it, until something in it changes. */
    fun toByteArray(): ByteArray = bytes

    /** This file where it takes the place of [other], whose usual places for texts stay. */
    fun after(other: FootprintFile?): FootprintFile = when {
        other == null -> this
        other.isSame(this) -> other
        else -> FootprintFile(plain, other.fields.values.toList())
    }

    /** The field called [name] of a part for which [level] is the angle of texts that are level, as it is where the part says nothing. */
    fun usualField(name: String, level: Angle): FootprintField = (fields[name] ?: unsaidField(name, Uuid.NIL)).levelled(Angle.ZERO, level)

    /** Counts the fields of the part that [other] was made for. This has to be before anything is written. */
    fun count(other: FootprintFile) {
        for ((name, found) in other.votes) {
            val count = votes.getOrPut(name) { LinkedHashMap() }
            for (field in found.keys) count[field] = (count[field] ?: 0) + 1
        }
    }

    companion object {
        /** The file that [part], seen from the front, would have, where [level] is the angle of texts that are level. */
        fun of(part: Footprint, contents: Footprint, level: Angle = Angle.ZERO, read: ByteArray? = null): FootprintFile =
            FootprintFile(contents, part.fields.map { it.levelled(level, Angle.ZERO).usual(contents) }, read)

        private fun FootprintField.usual(contents: Footprint): FootprintField {
            val text = when (name) {
                FootprintField.REFERENCE -> "REF**"
                FootprintField.VALUE -> contents.source.name
                else -> ""
            }
            val own = this.text
            return copy(text = BoardText(Uuid.NIL, StyledText(text, own.content.format), own.at, own.layer, own.isKnockout))
        }

        fun read(bytes: ByteArray): FootprintFile {
            val footprint = readFootprint(bytes, keepsLibrary = true).value
            return of(footprint, footprint.contents(), read = bytes)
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

    /** The sum of the file of a [board], the footprint files [used] by it, and [others] that its copper follows from. */
    internal fun sumOf(board: ByteArray, used: Set<String>, others: List<ByteArray>): Uuid =
        sumOf(listOf(board) + used.sorted().map { files.getValue(it).toByteArray() } + others)

    /** The names of all files, with what is in them. */
    fun toByteArrays(): Map<String, ByteArray> = files.keys.sorted().associateWith { files.getValue(it).toByteArray() }

    /** The shelf that knows the parts of a [board] that was just read, each with the name of its file. */
    internal fun withParts(board: String, parts: List<Pair<Footprint, String>>, copperLayers: Int): FootprintShelf =
        FootprintShelf(files, known + parts.groupBy({ PartKey(board, it.first.id) }) { (part, name) -> Known(part, copperLayers, name) })

    /** What is known of [part]: old files can have several parts of one id. */
    private fun List<Known>.of(part: Footprint): Known = find { it.part === part } ?: first()

    /** This with what [others] know of their boards, which were read with the same files. */
    fun knowing(others: Collection<FootprintShelf>): FootprintShelf =
        if (others.isEmpty()) this else FootprintShelf(files, others.fold(known) { all, other -> all + other.known })

    /**
     * The shelf with just the files that the parts of [boards] need, and those with the names [kept]. These stay as they are, as boards
     * need them that are not among those here.
     */
    fun updated(boards: Map<String, Board>, kept: Set<String> = emptySet()): FootprintShelf = Update(boards, kept).shelf()

    private class Wanted(val key: PartKey, val part: Footprint, val copperLayers: Int, val before: String?, val file: FootprintFile)

    private inner class Update(private val boards: Map<String, Board>, private val kept: Set<String>) {
        private val byContents = HashMap<Footprint, FootprintFile>()
        private val byFeatures = HashMap<List<Any>, MutableList<FootprintFile>>()

        /** The first file that is the same as this. */
        private fun FootprintFile.first(): FootprintFile {
            val alike = byFeatures.getOrPut(features) { ArrayList() }
            return alike.find(::isSame) ?: also(alike::add)
        }

        /** The files that have a name. */
        private val names = HashMap<FootprintFile, String>()

        fun shelf(): FootprintShelf {
            for (name in files.keys.sorted()) {
                val file = files.getValue(name)
                names.getOrPut(file.first()) { name }
            }
            val parts = boards.entries.sortedBy { it.key }.flatMap { (name, board) ->
                board.all<Footprint>().sortedWith(PartWriter.ORDER).map { wanted(name, it, board.layers.copperCount) }
            }
            val used = parts.mapNotNullTo(HashSet(kept)) { names[it.file] }
            for (part in parts) {
                if (part.file in names) continue
                // The file it had is still its own where nobody else needs that as it was.
                val name = part.before?.takeIf { it in files && it !in used } ?: freeName(part.file, used)
                names[part.file] = name
                used += name
            }
            return FootprintShelf(
                files.filterKeys { it in kept } +
                    parts.associate { names.getValue(it.file) to it.file }.mapValues { (name, file) -> file.after(files[name]) },
                parts.groupBy({ it.key }) { Known(it.part, it.copperLayers, names.getValue(it.file)) },
            )
        }

        private fun wanted(board: String, part: Footprint, copperLayers: Int): Wanted {
            val key = PartKey(board, part.id)
            val before = known[key]?.of(part)
            val old = before?.takeIf { it.isSame(part, copperLayers) }?.let { files[it.name] }
            val file = if (old !=
                null
            ) {
                old.first()
            } else {
                fileOf(part.fromFront(copperLayers), levelAngle(part.transform.rotation, part.isOnBack))
            }
            return Wanted(key, part, copperLayers, before?.name, file)
        }

        private fun fileOf(part: Footprint, level: Angle): FootprintFile = part.contents().let { contents ->
            FootprintFile.of(part, contents, level).let { file ->
                byContents.getOrPut(contents) { file.first() }.also { if (it !== file && it !in names) it.count(file) }
            }
        }

        /** A name with as much of the sum of what is in the [file] as no other name has. */
        private fun freeName(file: FootprintFile, used: Set<String>): String =
            partFileName(file.contents.source.name, file.sameness) { it !in used && it !in files }
    }

    companion object {
        /** The shelf of a project with these [files], by their names. */
        fun of(files: Map<String, ByteArray>): FootprintShelf =
            FootprintShelf(files.mapValues { (name, bytes) -> readPartFile(name) { FootprintFile.read(bytes) } }, emptyMap())

        /** The names of the footprint files that the [board] in a file needs, which is found without reading all of it. */
        fun namesIn(board: ByteArray): Set<String> {
            val names = HashSet<String>()
            YamlNode.of(board, PLACES).entries { key, parts ->
                if (key == "parts") {
                    parts.items { part -> part.entries { word, node -> if (word == "footprint") names += node.text() } }
                }
            }
            return names
        }
    }
}
