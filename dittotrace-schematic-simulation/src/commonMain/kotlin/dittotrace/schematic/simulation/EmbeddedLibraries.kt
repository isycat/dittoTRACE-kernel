package dittotrace.schematic.simulation

import dittotrace.model.EmbeddedFiles
import dittotrace.packing.PackingError
import dittotrace.packing.Zstd
import dittotrace.simulation.LibraryFile
import dittotrace.simulation.LibraryFiles

/** Libraries of models among the [embedded] files of a schematic, and for any other path those of [others]. */
class EmbeddedLibraries(private val embedded: EmbeddedFiles, private val others: LibraryFiles) : LibraryFiles {
    override fun find(path: String, from: String?): LibraryFile? {
        if (!path.startsWith(MARK)) return others.find(path.replace('\\', '/'), from)
        val file = embedded.files[path.removePrefix(MARK)] ?: return null
        return try {
            LibraryFile(path, Zstd.unpack(file.compressed.array).decodeToString())
        } catch (_: PackingError) {
            null
        }
    }

    private companion object {
        const val MARK = "kicad-embed://"
    }
}
