package dittotrace.bench

import dittotrace.project.ProjectDirectory

/** A folder on the disk. */
internal class Disk(private val folder: String) : ProjectDirectory {
    override fun read(path: String): ByteArray? = readWhole("$folder/$path")

    override fun list(path: String): List<String> = listFolder("$folder/$path")

    fun write(path: String, content: ByteArray) = writeWhole("$folder/$path", content)

    /** Writes [files] where there may be no folders for them yet. */
    fun writeAll(files: Map<String, ByteArray>) {
        for (sub in files.keys.mapTo(LinkedHashSet()) { it.substringBeforeLast('/', "") }) makeFolder("$folder/$sub")
        for ((path, content) in files) write(path, content)
    }
}

/** Where a folder for the projects can be; null where programs have no disk. */
internal expect val temporaryFolder: String?

internal expect fun makeFolder(path: String)

/** The names in a folder, those of other folders with a `/` at the end. */
internal expect fun listFolder(path: String): List<String>

/** What is in a file, or null where there is none. */
internal expect fun readWhole(path: String): ByteArray?

internal expect fun writeWhole(path: String, content: ByteArray)
