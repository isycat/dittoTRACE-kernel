package dittotrace.testkit

/** The bytes of a file of KiCad's source tree, such as `qa/data/pcbnew/issue18.kicad_pcb`. */
fun kicadFile(path: String): ByteArray = readFile("$KICAD_DIRECTORY/$path")

fun kicadText(path: String): String = kicadFile(path).decodeToString()

internal expect fun readFile(path: String): ByteArray
