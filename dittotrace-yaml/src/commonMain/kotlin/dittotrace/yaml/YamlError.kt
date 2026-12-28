package dittotrace.yaml

/**
 * A file that says something its reader does not understand, and the [line] where it does, counted from one. The [file] is there where
 * several were read.
 */
class YamlError(val reason: String, val line: Int, val file: String? = null) : Exception("$reason at line $line")
