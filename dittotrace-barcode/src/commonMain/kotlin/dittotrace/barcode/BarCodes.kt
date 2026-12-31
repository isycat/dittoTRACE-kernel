package dittotrace.barcode

/** Draws bars and gaps by turns, their [widths] given as digits. */
private fun bars(widths: String): Modules {
    val modules = Modules(widths.sumOf { it.digitToInt() }, 1)
    var x = 0
    widths.forEachIndexed { index, width -> repeat(width.digitToInt()) { modules[x++, 0] = index % 2 == 0 } }
    return modules
}

/** A code of letters, digits and a few signs, each of three wide and six narrow elements. */
fun code39(text: String): Code {
    val values = text.map { Code39.CHARACTERS.indexOf(it.uppercaseChar()) }
    return when {
        text.isEmpty() -> Code.Refused(Code.Reason.EMPTY)
        text.length > Code39.LONGEST -> Code.Refused(Code.Reason.TOO_LONG)
        values.any { it < 0 } -> Code.Refused(Code.Reason.WRONG_CHARACTER)
        else -> bars(Code39.START + values.joinToString("") { Code39.WIDTHS[it] } + Code39.STOP)
    }
}

private object Code39 {
    const val LONGEST = 86
    const val CHARACTERS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-. $/+%"
    const val START = "1211212111"
    const val STOP = "121121211"
    val WIDTHS: List<String> =
        (
            "1112212111 2112111121 1122111121 2122111111 1112211121 2112211111 1122211111 1112112121 " +
                "2112112111 1122112111 2111121121 1121121121 2121121111 1111221121 2111221111 1121221111 " +
                "1111122121 2111122111 1121122111 1111222111 2111111221 1121111221 2121111211 1111211221 " +
                "2111211211 1121211211 1111112221 2111112211 1121112211 1111212211 2211111121 1221111121 " +
                "2221111111 1211211121 2211211111 1221211111 1211112121 2211112111 1221112111 1212121111 " +
                "1212111211 1211121211 1112121211"
            ).split(' ')
}

/** A code of all characters of ISO 8859-1, with two digits in the room of one character where many stand together. */
fun code128(text: String): Code {
    val bytes = text.latinBytes()
    return when {
        text.isEmpty() -> Code.Refused(Code.Reason.EMPTY)
        bytes == null -> Code.Refused(Code.Reason.WRONG_CHARACTER)
        bytes.size > Code128.LONGEST -> Code.Refused(Code.Reason.TOO_LONG)
        else -> Code128(bytes).code()
    }
}

/** Which sets a character is in: A has the controls, B the small letters, C the pairs of digits. */
private enum class CharacterSet { A, B, C, ONE_OF_A, ONE_OF_B, A_OR_B, ANY }

private class Code128(private val bytes: IntArray) {
    private class Run(var set: CharacterSet, var length: Int)

    /** Whether a character over 127 is marked on its own, is in a stretch where all are over 127, or is not and stands in one. */
    private enum class High { NO, MARKED, STRETCH, LOW_IN_STRETCH }

    private val high = Array(bytes.size) { if (bytes[it] >= ASCII_END) High.MARKED else High.NO }
    private val values = ArrayList<Int>()

    fun code(): Code {
        markStretches()
        val sets = setsOf(runs())
        if (halfSymbols(sets) > MOST_SYMBOLS * 2) return Code.Refused(Code.Reason.TOO_LONG)
        write(sets)
        val check = values.withIndex().sumOf { (index, value) -> maxOf(index, 1) * value } % CHECK_BASE
        return bars((values + check).joinToString("") { WIDTHS[it] } + STOP)
    }

    private fun markStretches() {
        var length = 0
        for (i in bytes.indices) {
            length = if (high[i] == High.NO) 0 else length + 1
            val needed = if (i == bytes.lastIndex) LONG_AT_END else LONG
            if (length >= LONG) high.fill(High.STRETCH, i - LONG + 1, i + 1)
            if (length >= needed) high.fill(High.STRETCH, i - needed + 1, i + 1)
        }
        for (i in 1 until bytes.size) if (high[i - 1] == High.STRETCH && high[i] == High.NO) joinStretches(i)
    }

    /** Leaves the low characters from [start] in the stretch before them where they are too few to end it. */
    private fun joinStretches(start: Int) {
        val end = (start until bytes.size).firstOrNull { high[it] != High.NO } ?: bytes.size
        val next = (end until bytes.size).firstOrNull { high[it] == High.NO } ?: bytes.size
        val count = end - start
        if (count < LONG_AT_END || (count < LONG && next - end > 2)) high.fill(High.LOW_IN_STRETCH, start, end)
    }

    private fun runs(): MutableList<Run> {
        val runs = ArrayList<Run>()
        for (byte in bytes) {
            val set = usualSet(byte)
            if (runs.lastOrNull()?.set == set) runs.last().length++ else runs += Run(set, 1)
        }
        choose(runs)
        val joined = ArrayList<Run>()
        for (run in runs) if (joined.lastOrNull()?.set == run.set) joined.last().length += run.length else joined += run
        if (joined[0].set == CharacterSet.C && joined[0].length % 2 == 1) {
            if (joined.size == 1) joined += Run(CharacterSet.B, 0)
            joined[0].length--
            joined[1].length++
        }
        for (i in 1 until joined.size) {
            if (joined[i].set == CharacterSet.C && joined[i].length % 2 == 1) {
                joined[i - 1].length++
                joined[i].length--
            }
        }
        return joined
    }

    private fun usualSet(byte: Int): CharacterSet = when (byte and ASCII_END - 1) {
        in 0 until SPACE -> CharacterSet.ONE_OF_A
        in '0'.code..'9'.code -> if (byte < ASCII_END) CharacterSet.ANY else CharacterSet.A_OR_B
        in SPACE..LAST_OF_A -> CharacterSet.A_OR_B
        else -> CharacterSet.ONE_OF_B
    }

    /** Gives each run a set to stay in, or leaves it a single character of another. */
    private fun choose(runs: List<Run>) {
        runs.forEachIndexed { index, run ->
            val last = if (index > 0) runs[index - 1].set else null
            val next = runs.getOrNull(index + 1)?.set
            val isLong = run.length >= DIGITS_FOR_C || (runs.size == 1 && run.length == 2)
            val starts = run.length > 1 || last == null || last == CharacterSet.C
            run.set = when (run.set) {
                CharacterSet.ANY -> if (isLong) CharacterSet.C else eitherSet(last, next)
                CharacterSet.A_OR_B -> eitherSet(last, next)
                CharacterSet.ONE_OF_A ->
                    if (starts || last.isLikeA) CharacterSet.A else run.set
                CharacterSet.ONE_OF_B ->
                    if (starts || last.isLikeB) CharacterSet.B else run.set
                else -> run.set
            }
        }
    }

    private val CharacterSet.isLikeA: Boolean get() = this == CharacterSet.A || this == CharacterSet.ONE_OF_B
    private val CharacterSet.isLikeB: Boolean get() = this == CharacterSet.B || this == CharacterSet.ONE_OF_A

    private fun eitherSet(last: CharacterSet?, next: CharacterSet?): CharacterSet = when {
        last?.isLikeA == true -> CharacterSet.A
        last?.isLikeB == true -> CharacterSet.B
        next == CharacterSet.ONE_OF_A -> CharacterSet.A
        else -> CharacterSet.B
    }

    private fun setsOf(runs: List<Run>): List<CharacterSet> = runs.flatMap { run -> List(run.length) { run.set } }

    /** Twice the symbols that the text takes, as a digit in set C takes half of one. */
    private fun halfSymbols(sets: List<CharacterSet>): Int {
        var count = 0
        var last = sets[0]
        for (i in sets.indices) {
            val set = sets[i]
            if (set == CharacterSet.ONE_OF_A || set == CharacterSet.ONE_OF_B) {
                count += 2
            } else if (set != last) {
                last = set
                count += 2
            }
            if (high[i] == High.MARKED || high[i] == High.LOW_IN_STRETCH) count += 2
            if ((high[i] == High.STRETCH) != (i > 0 && high[i - 1] == High.STRETCH)) count += 2 * 2
            count += if (set == CharacterSet.C) 1 else 2
        }
        return count
    }

    private fun write(sets: List<CharacterSet>) {
        var set = sets[0]
        values += START_A + set.ordinal
        var isStretch = false
        var i = 0
        while (i < bytes.size) {
            if (sets[i] <= CharacterSet.C && sets[i] != set) {
                set = sets[i]
                values += TO_A - set.ordinal
            }
            // Set A and set B each have a sign of their own for characters over 127: the one that would latch to them.
            val mark = TO_A - set.ordinal
            val starts = high[i] == High.STRETCH && !isStretch
            val ends = high[i] == High.NO && isStretch && i > 0
            if ((starts || ends) && set != CharacterSet.C) {
                values += mark
                values += mark
                isStretch = starts
            }
            val isMarked = if (isStretch) high[i] == High.LOW_IN_STRETCH else high[i] == High.MARKED
            if (isMarked && set != CharacterSet.C) values += mark
            i = writeCharacter(i, sets[i])
        }
    }

    private fun writeCharacter(i: Int, set: CharacterSet): Int {
        if (set == CharacterSet.C) {
            values += (bytes[i] - '0'.code) * TEN + bytes[i + 1] - '0'.code
            return i + 2
        }
        if (set == CharacterSet.ONE_OF_A || set == CharacterSet.ONE_OF_B) values += SHIFT
        val low = bytes[i] and ASCII_END - 1
        values += if (low < SPACE) low + CONTROLS else low - SPACE
        return i + 1
    }

    companion object {
        const val LONGEST = 256
        private const val MOST_SYMBOLS = 99
        private const val LONG = 5
        private const val LONG_AT_END = 3
        private const val DIGITS_FOR_C = 4
        private const val SPACE = 32
        private const val LAST_OF_A = 95
        private const val CONTROLS = 64
        private const val START_A = 103
        private const val TO_A = 101
        private const val SHIFT = 98
        private const val CHECK_BASE = 103
        private const val STOP = "2331112"
        private val WIDTHS: List<String> =
            (
                "212222 222122 222221 121223 121322 131222 122213 122312 132212 221213 221312 231212 112232 122132 " +
                    "122231 113222 123122 123221 223211 221132 221231 213212 223112 312131 311222 321122 321221 312212 " +
                    "322112 322211 212123 212321 232121 111323 131123 131321 112313 132113 132311 211313 231113 231311 " +
                    "112133 112331 132131 113123 113321 133121 313121 211331 231131 213113 213311 213131 311123 311321 " +
                    "331121 312113 312311 332111 314111 221411 431111 111224 111422 121124 121421 141122 141221 112214 " +
                    "112412 122114 122411 142112 142211 241211 221114 413111 241112 134111 111242 121142 121241 114212 " +
                    "124112 124211 411212 421112 421211 212141 214121 412121 111143 111341 131141 114113 114311 411113 " +
                    "411311 113141 114131 311141 411131 211412 211214 211232 211133"
                ).split(' ')
    }
}
