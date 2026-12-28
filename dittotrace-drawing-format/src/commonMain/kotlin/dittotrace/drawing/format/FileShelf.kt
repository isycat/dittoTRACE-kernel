package dittotrace.drawing.format

import dittotrace.files.embeddedChecksum
import dittotrace.files.embeddedFile
import dittotrace.files.embeddedKind
import dittotrace.files.unpacked
import dittotrace.model.Bytes
import dittotrace.model.EmbeddedFile
import dittotrace.model.EmbeddedFiles
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag

/**
 * The files that a project holds beside its boards and sheets: pictures, data sheets, fonts and the like. They keep the names they have,
 * and none is ever taken away here, as users can put files there themselves.
 */
class FileShelf private constructor(private val files: Map<String, Bytes>, private val names: Map<String, List<String>>) {
    constructor(files: Map<String, Bytes> = emptyMap()) :
        this(files, files.keys.sorted().groupBy { embeddedChecksum(files.getValue(it).array) })

    /** The names of all files, with what is in them. */
    fun toByteArrays(): Map<String, ByteArray> = files.keys.sorted().associateWith { files.getValue(it).array }

    fun find(name: String): Bytes? = files[name]

    /** The name of the file with this [checksum]: [wish] where that is one of several, and null where there is none. */
    fun nameOf(checksum: String, wish: String = ""): String? = names[checksum]?.let { if (wish in it) wish else it.first() }

    fun nameOf(picture: Bytes): String = checkNotNull(nameOf(embeddedChecksum(picture.array))) { "a picture that is not on the shelf" }

    /** This with [pictures] and the files embedded in a design, where they are not here yet. */
    fun with(pictures: Collection<Bytes>, embedded: Collection<EmbeddedFile>): FileShelf {
        val all = HashMap(files)
        val known = HashMap(names)
        fun add(checksum: String, wish: String, content: Bytes) {
            var name = wish
            var digits = SHORTEST_SUM
            while (all.keys.any { it.equals(name, ignoreCase = true) }) name = wish.withSum(checksum.take(digits++))
            all[name] = content
            known[checksum] = known[checksum].orEmpty() + name
        }
        for (picture in pictures) {
            val checksum = embeddedChecksum(picture.array)
            if (checksum in known) continue
            add(checksum, "picture.${endingOf(picture.array)}".withSum(checksum.take(SHORTEST_SUM)), picture)
        }
        for (file in embedded.sortedBy { it.name }) {
            if (file.checksum in known) continue
            // What is damaged or not there at all can't be kept.
            val content = file.unpacked() ?: continue
            val checksum = embeddedChecksum(content)
            if (checksum !in known) add(checksum, safeName(file.name), Bytes(content))
            if (checksum != file.checksum) known[file.checksum] = known.getValue(checksum)
        }
        return FileShelf(all, known)
    }

    private fun String.withSum(sum: String): String {
        val dot = lastIndexOf('.').let { if (it < 0) length else it }
        return "${take(dot)}_${sum.lowercase()}${drop(dot)}"
    }

    private companion object {
        const val SHORTEST_SUM = 4
        const val REFUSED = "<>:\"/\\|?*"

        /** The [name] without what the names of files can't have on some system. */
        fun safeName(name: String): String = name.map { if (it in REFUSED || it < ' ') '_' else it }.joinToString("")
            .trimEnd('.', ' ').trimStart('.').ifEmpty { "file" }

        fun endingOf(picture: ByteArray): String = when (picture.firstOrNull()?.toInt()?.and(BYTE)) {
            PNG -> "png"
            JPEG -> "jpg"
            GIF -> "gif"
            BMP -> "bmp"
            else -> "img"
        }

        const val BYTE = 0xFF
        const val PNG = 0x89
        const val JPEG = 0xFF
        const val GIF = 0x47
        const val BMP = 0x42
    }
}

/** Writes which files of the [shelf] a design carries with it. */
fun YamlWriter.carriedFiles(files: EmbeddedFiles, shelf: FileShelf) {
    if (files.hasFonts) flag("carries fonts", true)
    list(
        "files",
        files.files.values.sortedBy {
            it.name
        }.mapNotNull { file -> shelf.nameOf(file.checksum, file.name)?.let { file to it } },
    ) {
        val (file, name) = it
        item {
            text("file", name)
            if (file.name != name) text("name", file.name)
            if (file.kind != embeddedKind(file.name)) text("kind", file.kind.name.lowercase())
        }
    }
}

/** Reads the files that a design carries with it. */
fun YamlNode.carriedFiles(shelf: FileShelf): Map<String, EmbeddedFile> = list { node ->
    val entries = Entries(node)
    val name = entries.need("file").text()
    val content = shelf.find(name) ?: node.fail("There is no file '$name' in this project")
    val own = entries.take("name")?.text() ?: name
    val kind = entries.take("kind")?.let { word ->
        EmbeddedFile.Kind.entries.find { it.name.lowercase() == word.text() } ?: word.fail("'${word.text()}' is no kind of file")
    }
    entries.finish()
    embeddedFile(own, content.array, kind ?: embeddedKind(own))
}.associateBy { it.name }
