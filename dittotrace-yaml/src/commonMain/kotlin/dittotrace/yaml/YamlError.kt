package dittotrace.yaml

/** A file that says something its reader does not understand, and the [line] where it does, counted from one. */
class YamlError(val reason: String, val line: Int) : Exception("$reason at line $line")
