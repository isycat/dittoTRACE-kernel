package dittotrace.drawing.format

import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter

/** What each file of a project starts with: that it is one of dittoTRACE, the version of the format, and what [kind] of file it is. */
object FileHead {
    private const val FORMAT = "dittotrace"

    /** The newest version of the format that there is. A file gets the lowest one that can hold what it says. */
    private const val VERSION = 2L

    /** What a project's file starts with, which tells it from one that a whole project is packed in. */
    const val START: String = "format: $FORMAT"

    /** Starts a file of the [kind] with the [version] that it needs. */
    fun write(yaml: YamlWriter, kind: String, version: Long = 1) {
        yaml.text("format", FORMAT)
        yaml.line("version") { whole(version) }
        yaml.text("kind", kind)
    }

    /** Checks the entry at [key], and says whether it is one of these. */
    fun read(key: String, node: YamlNode, kind: String): Boolean {
        when (key) {
            "format" -> if (node.text() != FORMAT) node.fail("This is no file of dittoTRACE")
            "version" -> if (node.only { whole() } > VERSION) node.fail("A newer dittoTRACE made this file, and this one can't read it")
            "kind" -> if (node.text() != kind) node.fail("There should be a $kind in this file, and not a ${node.text()}")
            else -> return false
        }
        return true
    }
}
