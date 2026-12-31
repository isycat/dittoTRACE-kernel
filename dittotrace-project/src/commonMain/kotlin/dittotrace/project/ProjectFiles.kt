package dittotrace.project

import dittotrace.packing.PackingError
import dittotrace.packing.ZipEntry

/**
 * The files of a project, by path. Those of a project in one file are only unpacked when they are asked for, and stay packed when that is
 * saved again, as models of parts can be larger than all the rest. Files are never changed, so [plus] and [minus] give others.
 */
class ProjectFiles internal constructor(private val held: Map<String, ZipEntry>) : AbstractMap<String, ByteArray>() {
    override val size: Int get() = held.size

    override val keys: Set<String> get() = held.keys

    override val entries: Set<Map.Entry<String, ByteArray>> = object : AbstractSet<Map.Entry<String, ByteArray>>() {
        override val size: Int get() = held.size

        override fun iterator(): Iterator<Map.Entry<String, ByteArray>> = held.values.asSequence().map(::File).iterator()
    }

    private inner class File(private val entry: ZipEntry) : Map.Entry<String, ByteArray> {
        override val key: String get() = entry.name

        override val value: ByteArray get() = unpacked(entry)

        override fun equals(other: Any?): Boolean = other is Map.Entry<*, *> && key == other.key && value == other.value

        override fun hashCode(): Int = key.hashCode() xor value.hashCode()

        override fun toString(): String = key
    }

    override fun containsKey(key: String): Boolean = key in held

    override fun get(key: String): ByteArray? = held[key]?.let(::unpacked)

    private fun unpacked(entry: ZipEntry): ByteArray = try {
        entry.bytes
    } catch (error: PackingError) {
        throw ProjectError("${entry.name}: The file is damaged: ${error.message}", error)
    }

    operator fun plus(file: Pair<String, ByteArray>): ProjectFiles = edited { this[file.first] = file.second }

    operator fun minus(path: String): ProjectFiles = ProjectFiles(held - path)

    operator fun minus(paths: Set<String>): ProjectFiles = ProjectFiles(held - paths)

    /** Whether the file at [path] is there with the same in it as in [other]. */
    internal fun isSame(path: String, other: ProjectFiles): Boolean {
        val (own, others) = (held[path] ?: return false) to (other.held[path] ?: return false)
        return own === others || unpacked(own).contentEquals(unpacked(others))
    }

    /** The files in their order in a project that is one file. */
    internal fun packed(): List<ZipEntry> = held.keys.sorted().map(held::getValue)

    internal fun edited(change: Editor.() -> Unit): ProjectFiles = ProjectFiles(Editor().apply(change).files)

    /** Files that are written again with the same in them stay the same. */
    internal inner class Editor {
        val files = HashMap(held)

        operator fun set(path: String, content: ByteArray) {
            val before = held[path]
            val isSame = before != null && unpacked(before).let { it === content || it.contentEquals(content) }
            files[path] = if (before != null && isSame) before else entryOf(path, content)
        }

        operator fun minusAssign(paths: Collection<String>) {
            files -= paths.toSet()
        }
    }

    companion object {
        internal fun of(files: Map<String, ByteArray>): ProjectFiles =
            files as? ProjectFiles ?: ProjectFiles(files.mapValues { (path, content) -> entryOf(path, content) })

        /** Filled copper is not packed: the file gets a little larger, and is there sooner. */
        private fun entryOf(path: String, content: ByteArray) =
            ZipEntry(path, content, if (path.startsWith(CACHE)) ZipEntry.Packing.NONE else ZipEntry.Packing.QUICK)
    }
}
