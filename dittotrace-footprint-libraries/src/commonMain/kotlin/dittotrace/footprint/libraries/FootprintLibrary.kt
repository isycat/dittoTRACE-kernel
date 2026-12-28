package dittotrace.footprint.libraries

import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.files.FootprintFormat
import dittotrace.board.files.ReadResult
import dittotrace.board.files.footprintFormat
import dittotrace.board.files.limitedTo
import dittotrace.board.files.readFootprint
import dittotrace.board.files.writeFootprint
import dittotrace.model.LibraryId
import dittotrace.model.compareNatural
import dittotrace.syntax.SyntaxError

/**
 * A `.pretty` folder of footprints called [name]. [files] are the contents of its `.kicad_mod` files, by the names of the footprints:
 * those are what the files are called, whatever is written in them. A library never changes: edits give another one, in which the files
 * of all other footprints are the same, byte by byte.
 */
class FootprintLibrary(val name: String, val files: Map<String, ByteArray> = emptyMap()) {
    /** The names of all footprints, those with numbers in their order. */
    val names: List<String> by lazy(LazyThreadSafetyMode.PUBLICATION) { files.keys.sortedWith(::compareNatural) }

    operator fun contains(name: String): Boolean = name in files

    /** Reads the footprint called [name], or stops with a [SyntaxError]. Null where there is none. */
    fun open(name: String): ReadResult<Footprint>? = files[name]?.let { file ->
        val read = readFootprint(file)
        ReadResult(read.value.copy(source = LibraryId(this.name, name)), read.warnings)
    }

    /** Reads all footprints. One that cannot be read does not keep the others from being read. */
    fun openAll(): OpenedLibrary {
        val footprints = ArrayList<Footprint>(files.size)
        val problems = LinkedHashMap<String, String>()
        for (name in names) {
            try {
                open(name)?.let { footprints += it.value }
            } catch (error: SyntaxError) {
                problems[name] = error.message.orEmpty()
            }
        }
        return OpenedLibrary(footprints, problems)
    }

    /** The oldest version of KiCad that opens all files here. */
    val format: FootprintFormat by lazy(LazyThreadSafetyMode.PUBLICATION) {
        files.values.maxOfOrNull(::footprintFormat) ?: FootprintFormat.KICAD_11
    }

    /** The format in which [footprint] is saved here: that of its file or else of the library, or the next that holds all of it. */
    fun formatFor(footprint: Footprint): FootprintFormat {
        val usual = files[footprint.source.name]?.let(::footprintFormat) ?: format
        return FootprintFormat.entries.first { it >= usual && footprint.limitedTo(it).lost.isEmpty() }
    }

    /** What keeps a footprint from being called [name] here; null where nothing does. */
    fun problemWithName(name: String): NameProblem? = when {
        name.isBlank() || name.trim() != name -> NameProblem.EMPTY
        name.any { it in LibraryId.FORBIDDEN || it in FORBIDDEN_IN_FILES } -> NameProblem.CHARACTERS
        name in files -> NameProblem.TAKEN
        files.keys.any { it.equals(name, ignoreCase = true) } -> NameProblem.TAKEN_IN_OTHER_CASE
        else -> null
    }

    /** A name like [wanted] that is free here. */
    fun freeName(wanted: String): String {
        val clean = wanted.trim().map { if (it in LibraryId.FORBIDDEN || it in FORBIDDEN_IN_FILES) '_' else it }.joinToString("")
            .ifEmpty { UNNAMED }
        return generateSequence(1) { it + 1 }.map { if (it == 1) clean else "${clean}_$it" }.first { problemWithName(it) == null }
    }

    /** This with [footprint] saved under the name it has, in place of any of that name. Its file stays as it is where nothing changed. */
    fun with(footprint: Footprint, format: FootprintFormat = formatFor(footprint)): FootprintLibrary {
        val name = footprint.source.name
        if (name !in files) problemWithName(name)?.let { throw FootprintNameError(name, it) }
        val now = footprint.copy(source = LibraryId("", name))
        val file = files[name]
        if (file != null && footprintFormat(file) == format && isSame(file, now)) return this
        return FootprintLibrary(this.name, files + (name to writeFootprint(now, format)))
    }

    private fun isSame(file: ByteArray, footprint: Footprint): Boolean {
        val before = try {
            readFootprint(file).value
        } catch (_: SyntaxError) {
            return false
        }
        return writeFootprint(before.copy(source = footprint.source)).contentEquals(writeFootprint(footprint))
    }

    /** This with the footprint called [old] called [new]. Its value goes along where that was its name. */
    fun renamed(old: String, new: String): FootprintLibrary {
        val footprint = open(old)?.value ?: return this
        if (old == new) return this
        val without = without(listOf(old))
        return without.with(footprint.called(new), footprintFormat(files.getValue(old)))
    }

    /** This with what [change] makes of the footprints called [names]; those that cannot be read stay as they are. */
    fun edited(names: Collection<String> = this.names, change: (Footprint) -> Footprint): FootprintLibrary =
        names.fold(this) { library, name ->
            val before = try {
                library.open(name)?.value
            } catch (_: SyntaxError) {
                null
            }
            val after = before?.let(change)
            if (after == null || after === before) library else library.with(after.copy(source = before.source))
        }

    /** Every footprint saved for the version of KiCad of [format]. */
    fun savedAs(format: FootprintFormat): FootprintLibrary = FootprintLibrary(
        name,
        files.mapValues { (name, file) ->
            if (footprintFormat(file) == format) file else writeFootprint(readFootprint(file).value.called(name), format)
        },
    )

    companion object {
        const val EXTENSION: String = "kicad_mod"
        const val FOLDER: String = "pretty"
        private const val UNNAMED = "Footprint"

        /** What the file system of some computer does not take. */
        private const val FORBIDDEN_IN_FILES = "/|*?"

        fun fileName(name: String): String = "$name.$EXTENSION"

        /** The library in a [folder], with the contents of its files by their names there. Files of other kinds are left alone. */
        fun ofFolder(folder: String, files: Map<String, ByteArray>): FootprintLibrary = FootprintLibrary(
            folder.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').removeSuffix(".$FOLDER"),
            files.filterKeys { it.endsWith(".$EXTENSION") && '/' !in it }.mapKeys { it.key.removeSuffix(".$EXTENSION") },
        )
    }
}

fun FootprintLibrary.without(names: Collection<String>): FootprintLibrary = FootprintLibrary(name, files - names.toSet())

/** What has to be done in the folder of [before] so that it holds this library. */
fun FootprintLibrary.changesSince(before: FootprintLibrary): LibraryChanges = LibraryChanges(
    files.filter { (name, file) -> before.files[name]?.contentEquals(file) != true }.mapKeys { FootprintLibrary.fileName(it.key) },
    (before.files.keys - files.keys).mapTo(LinkedHashSet(), FootprintLibrary::fileName),
)

/** All that could be read of a library, and for each footprint that could not, the reason. */
class OpenedLibrary(val footprints: List<Footprint>, val problems: Map<String, String>)

/** Files of a library by their names in its folder: what to write, and which to delete. */
class LibraryChanges(val written: Map<String, ByteArray>, val removed: Set<String>) {
    val isEmpty: Boolean get() = written.isEmpty() && removed.isEmpty()
}

/** Why a footprint cannot have a name. Computers that take capitals for small letters would mix up two that differ in nothing else. */
enum class NameProblem { EMPTY, CHARACTERS, TAKEN, TAKEN_IN_OTHER_CASE }

class FootprintNameError(val name: String, val problem: NameProblem) :
    IllegalArgumentException("No footprint can be called '$name' here: $problem")

/** This under another [name]. Its value is changed too where it was the name before. */
fun Footprint.called(name: String): Footprint {
    val before = source.name
    return copy(
        source = source.copy(name = name),
        fields = fields.map { if (it.name == FootprintField.VALUE && it.value == before) it.withValue(name) else it },
    )
}
