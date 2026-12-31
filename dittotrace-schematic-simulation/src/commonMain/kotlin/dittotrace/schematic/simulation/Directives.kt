package dittotrace.schematic.simulation

/** Whether a [text] on a sheet holds a line that is an instruction for SPICE. All of the text is then given to it. */
internal fun isForSpice(text: String): Boolean = text.uppercase().split('\r', '\n').any { line ->
    if (line.startsWith('.')) firstWord(line) in INSTRUCTIONS else isCoupling(line)
}

/** Whether the [text] tells SPICE what to simulate. */
internal fun isCommand(text: String): Boolean = firstWord(text.uppercase()) in COMMANDS

private fun firstWord(line: String) = line.takeWhile { !it.isWhitespace() }

/** Whether the line couples two inductors, as `K1 L1 L2 0.9`. */
private fun isCoupling(line: String): Boolean {
    if (!line.startsWith('K')) return false
    val words = line.split(' ', '\t').filter { it.isNotEmpty() }
    return words.size > COUPLING_NAMES && words[1].startsWith('L') && words[2].startsWith('L')
}

private const val COUPLING_NAMES = 3
private val COMMANDS = setOf(".AC", ".DC", ".TRAN", ".OP", ".DISTO", ".NOISE", ".PZ", ".SENS", ".TF")
private val INSTRUCTIONS =
    COMMANDS +
        setOf(
            ".CONTROL", ".CSPARAM", ".ELSE", ".ELSEIF", ".END", ".ENDC", ".ENDIF", ".ENDS", ".FOUR", ".FUNC", ".GLOBAL", ".IC", ".IF",
            ".INCLUDE", ".LIB", ".MEAS", ".MODEL", ".NODESET", ".OPTIONS", ".PARAM", ".PLOT", ".PRINT", ".PROBE", ".SAVE", ".SP",
            ".SUBCKT", ".TEMP", ".TITLE", ".WIDTH",
        )
