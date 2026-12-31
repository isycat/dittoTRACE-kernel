package dittotrace.barcode

/** How data matrix codes write characters. All but the first two and [BYTES] write three or four of them in fewer bytes. */
private enum class MatrixMode(val latch: Int) {
    PLAIN(254),
    CAPITALS(230),
    SMALL(239),
    EDI(238),
    SIX_BIT(240),
    BYTES(231),
    ;

    val isTriple: Boolean get() = this == CAPITALS || this == SMALL
}

/** Finds how [text] takes the fewest bytes in a data matrix code, and writes them. */
internal class MatrixText(private val text: IntArray, private val charset: Int?) {
    private val out = ArrayList<Int>()
    private var start = 0
    private var end = text.size

    /** Values that wait until there are enough of them for whole bytes. */
    private val waiting = ArrayDeque<Int>()
    private var bytesStart = 0

    fun written(): IntArray {
        writeFrame()
        if (charset != null) {
            out += CHARSET
            out += charset + 1
        }
        val modes = CheapestModes(text.copyOfRange(start, end)).modes()
        var mode = MatrixMode.PLAIN
        var i = start
        while (i < end) {
            val next = modes[i - start]
            if (next != mode) {
                leave(mode, i)
                enter(next)
                mode = next
            }
            i += write(mode, i)
        }
        finish(mode)
        return out.toIntArray()
    }

    /** One byte stands for the head and the end that texts of a well known form have. */
    private fun writeFrame() {
        val isFramed = text.size >= FRAME_HEAD.length + FRAME_END.length &&
            FRAME_HEAD.indices.all { i -> text[i] == FRAME_HEAD[i].code || (i == FRAME_KIND && text[i] == '6'.code) } &&
            FRAME_END.indices.all { i -> text[text.size - FRAME_END.length + i] == FRAME_END[i].code }
        if (!isFramed) return
        out += if (text[FRAME_KIND] == '5'.code) FRAME_5 else FRAME_6
        start = FRAME_HEAD.length
        end -= FRAME_END.length
    }

    private fun enter(mode: MatrixMode) {
        if (mode == MatrixMode.PLAIN) return
        out += mode.latch
        if (mode == MatrixMode.BYTES) {
            bytesStart = out.size
            out += 0
        }
    }

    private fun leave(mode: MatrixMode, i: Int) {
        when (mode) {
            MatrixMode.PLAIN -> Unit
            MatrixMode.CAPITALS, MatrixMode.SMALL, MatrixMode.EDI -> {
                waiting.clear()
                out += MatrixMode.PLAIN.latch
            }
            MatrixMode.SIX_BIT -> {
                val rest = plainSize(text, end, i)
                if (rest == 0 || roomLeft(out.size + rest, waiting.size) > 2 - rest) waiting += END_OF_SIX_BIT
                writeSixBits(isEnd = true)
            }
            MatrixMode.BYTES -> {
                writeBytesLength()
                hideBytes()
            }
        }
    }

    /** Writes the character at [i], or two digits there, and returns how many it wrote. */
    private fun write(mode: MatrixMode, i: Int): Int {
        when (mode) {
            MatrixMode.PLAIN -> return writePlain(i)
            MatrixMode.CAPITALS, MatrixMode.SMALL -> {
                waiting += tripleValues(text[i], mode)
                writeTriples()
            }
            MatrixMode.EDI -> {
                waiting += ediValue(text[i])
                writeTriples()
            }
            MatrixMode.SIX_BIT -> {
                waiting += text[i] and 0x3f
                if (waiting.size >= 4) writeSixBits(isEnd = false)
            }
            MatrixMode.BYTES -> out += text[i]
        }
        return 1
    }

    private fun writePlain(i: Int): Int {
        if (i + 1 < end && text[i].isDigit && text[i + 1].isDigit) {
            out += (text[i] - '0'.code) * 10 + text[i + 1] - '0'.code + TWO_DIGITS
            return 2
        }
        if (text[i] >= ASCII_END) out += HIGH
        out += text[i] % ASCII_END + 1
        return 1
    }

    private fun writeTriples() {
        while (waiting.size >= 3) {
            val value = waiting.removeFirst() * 1600 + waiting.removeFirst() * 40 + waiting.removeFirst() + 1
            out += value shr BYTE
            out += value and HIGHEST_BYTE
        }
    }

    private fun writeSixBits(isEnd: Boolean) {
        while (waiting.size >= 4 || (isEnd && waiting.isNotEmpty())) {
            val count = minOf(waiting.size, 4)
            val value = (0 until 4).fold(0) { sum, _ -> sum shl 6 or (waiting.removeFirstOrNull() ?: 0) }
            for (byte in 0 until minOf(count, 3)) out += value shr 2 * BYTE - byte * BYTE and HIGHEST_BYTE
        }
    }

    private fun writeBytesLength() {
        val count = out.size - bytesStart - 1
        if (count < LONG_BYTES) {
            out[bytesStart] = count
        } else {
            out[bytesStart] = LONG_BYTES - 1 + count / LONG_BYTES
            out.add(bytesStart + 1, count % LONG_BYTES)
        }
    }

    /** Adds to each byte a value that changes from place to place. */
    private fun hideBytes() {
        for (i in bytesStart until out.size) out[i] = out[i] + (149 * (i + 1)) % 255 + 1 and HIGHEST_BYTE
    }

    private fun finish(mode: MatrixMode) {
        val room = roomLeft(out.size, waiting.size)
        when (mode) {
            MatrixMode.PLAIN -> Unit
            MatrixMode.CAPITALS, MatrixMode.SMALL -> finishTriples(mode, room)
            MatrixMode.EDI -> {
                if (room > 0 && (room != 1 || waiting.size != 1)) out += MatrixMode.PLAIN.latch
                writeLast(waiting.size)
            }
            MatrixMode.SIX_BIT -> if (room <= 2 && waiting.size <= room) {
                writeLast(waiting.size)
            } else {
                waiting += END_OF_SIX_BIT
                writeSixBits(isEnd = true)
            }
            MatrixMode.BYTES -> {
                if (room > 0) writeBytesLength()
                hideBytes()
            }
        }
    }

    private fun writeLast(count: Int) {
        for (i in end - count until end) out += text[i] + 1
    }

    private fun finishTriples(mode: MatrixMode, room: Int) {
        when {
            waiting.isEmpty() -> if (room > 0) out += MatrixMode.PLAIN.latch
            waiting.size == 2 && room == 2 -> {
                waiting += 0
                writeTriples()
            }
            waiting.size == 1 && room <= 2 && isShortTriple(text[end - 1], mode) -> {
                if (room > 1) out += MatrixMode.PLAIN.latch
                writeLast(1)
            }
            else -> {
                // Goes back to where a character ended together with a pair of bytes, and writes the rest in plain.
                var i = end
                var open = waiting.size
                var values = 0
                while (i > start && open % 3 != 0) {
                    val count = tripleValues(text[--i], mode).size
                    values += count
                    open -= count
                }
                repeat(values / 3 * 2) { out.removeAt(out.lastIndex) }
                out += MatrixMode.PLAIN.latch
                while (i < end) i += writePlain(i)
            }
        }
    }

    private companion object {
        const val CHARSET = 241
        const val HIGH = 235
        const val TWO_DIGITS = 130
        const val END_OF_SIX_BIT = 31
        const val LONG_BYTES = 250
        const val FRAME_HEAD = "[)>\u001e05\u001d"
        const val FRAME_KIND = 5
        const val FRAME_END = "\u001e\u0004"
        const val FRAME_5 = 236
        const val FRAME_6 = 237
    }
}

/** The bytes that are free after [size] of them in the smallest code that has room for those and [more]. */
private fun roomLeft(size: Int, more: Int = 0): Int = matrixSizeFor(size + more).dataBytes - size

/** Whether [character] is one value in a mode of triples: a letter of the case it is for, a digit or a space. */
private fun isShortTriple(character: Int, mode: MatrixMode): Boolean =
    character == ' '.code || character.isDigit || character in (if (mode == MatrixMode.CAPITALS) CAPITALS else SMALL)

private val CAPITALS = 'A'.code..'Z'.code
private val SMALL = 'a'.code..'z'.code

/** The values of [character] in a mode of triples: that of itself, after those of the set it is in where that is not the first. */
private fun tripleValues(character: Int, mode: MatrixMode): List<Int> {
    if (character >= ASCII_END) return listOf(1, 30) + tripleValues(character - ASCII_END, mode)
    val letters = if (mode == MatrixMode.CAPITALS) CAPITALS else SMALL
    return when (character) {
        ' '.code -> listOf(3)
        in '0'.code..'9'.code -> listOf(character - '0'.code + 4)
        in letters -> listOf(character - letters.first + 14)
        in 0 until ' '.code -> listOf(0, character)
        in '!'.code..'/'.code -> listOf(1, character - '!'.code)
        in ':'.code..'@'.code -> listOf(1, character - ':'.code + 15)
        in '['.code..'_'.code -> listOf(1, character - '['.code + 22)
        // What is left are the letters of the other case, and the signs around the small ones.
        in CAPITALS -> listOf(2, character - CAPITALS.first + 1)
        else -> listOf(2, character - '`'.code)
    }
}

private const val EDI_SIGNS = "\r*> "

private fun ediValue(character: Int): Int = when (character) {
    in '0'.code..'9'.code -> character - '0'.code + 4
    in CAPITALS -> character - CAPITALS.first + 14
    else -> EDI_SIGNS.indexOf(character.toChar())
}

private fun isEdi(character: Int) = character.isDigit || character in CAPITALS || character.toChar() in EDI_SIGNS

private fun isSixBit(character: Int) = character in ' '.code..'^'.code

/** How many bytes the characters from [from] take in plain where that is one or two, and 0 otherwise. */
private fun plainSize(text: IntArray, end: Int, from: Int): Int {
    fun digit(i: Int) = text[from + i].isDigit
    fun low(i: Int) = text[from + i] < ASCII_END
    return when (end - from) {
        1 -> if (low(0)) 1 else 0
        2 -> if (digit(0) && digit(1)) {
            1
        } else if (low(0) && low(1)) {
            2
        } else {
            0
        }
        3 -> if ((digit(0) && digit(1) && low(2)) || (low(0) && digit(1) && digit(2))) 2 else 0
        4 -> if ((0 until 4).all(::digit)) 2 else 0
        else -> 0
    }
}

/** Goes over a text once, and keeps the cheapest way to each place in each mode. */
private class CheapestModes(private val text: IntArray) {
    /** A step of [length] characters in [mode], after which the text goes on in [endMode] and [size] bytes are written. */
    private class Step(val mode: MatrixMode, val endMode: MatrixMode, val length: Int, val size: Int, val bytes: Int, val previous: Step?)

    private val best = arrayOfNulls<Step>((text.size + 1) * MatrixMode.entries.size)

    private fun at(place: Int, mode: MatrixMode) = place * MatrixMode.entries.size + mode.ordinal

    fun modes(): Array<MatrixMode> {
        if (text.isNotEmpty()) addSteps(0, null)
        for (place in 1 until text.size) for (mode in MatrixMode.entries) best[at(place, mode)]?.let { addSteps(place, it) }
        val modes = Array(text.size) { MatrixMode.PLAIN }
        var step = MatrixMode.entries.mapNotNull { best[at(text.size, it)] }.minByOrNull { it.size }
        var end = text.size
        while (step != null) {
            modes.fill(step.mode, end - step.length, end)
            end -= step.length
            step = step.previous
        }
        return modes
    }

    private fun addSteps(from: Int, previous: Step?) {
        if (previous?.endMode != MatrixMode.SIX_BIT) {
            val isPair = from + 1 < text.size && text[from].isDigit && text[from + 1].isDigit
            add(MatrixMode.PLAIN, from, if (isPair) 2 else 1, previous)
            if (isPair && previous?.mode == MatrixMode.PLAIN) return
            addTriples(MatrixMode.CAPITALS, from, previous)
            addTriples(MatrixMode.SMALL, from, previous)
            if (from + 2 < text.size && (0..2).all { isEdi(text[from + it]) }) add(MatrixMode.EDI, from, 3, previous)
            add(MatrixMode.BYTES, from, 1, previous)
        }
        var length = 0
        while (length < 4 && from + length < text.size && isSixBit(text[from + length])) {
            length++
            if (length > 1) add(MatrixMode.SIX_BIT, from, length, previous)
        }
    }

    /** Adds the step over the fewest characters whose values fill whole bytes. */
    private fun addTriples(mode: MatrixMode, from: Int, previous: Step?) {
        var values = 0
        for (i in from until text.size) {
            values += tripleCount(text[i], mode)
            if (values % 3 == 0 || (values % 3 == 2 && i == text.lastIndex)) {
                add(mode, from, i - from + 1, previous, (values + 2) / 3 * 2)
                return
            }
        }
    }

    private fun tripleCount(character: Int, mode: MatrixMode): Int {
        val high = if (character >= ASCII_END) 2 else 0
        return high + if (isShortTriple(character % ASCII_END, mode)) 1 else 2
    }

    private fun add(mode: MatrixMode, from: Int, length: Int, previous: Step?, tripleBytes: Int = 0) {
        val last = previous?.endMode ?: MatrixMode.PLAIN
        val isNew = last != mode
        val leaves = if (isNew && last != MatrixMode.PLAIN && last != MatrixMode.BYTES) 1 else 0
        val before = (previous?.size ?: 0) + leaves
        val place = from + length
        var bytes = 0
        var endMode = mode
        val size = when (mode) {
            MatrixMode.PLAIN -> before + if (text[from] >= ASCII_END) 2 else 1
            MatrixMode.BYTES -> {
                bytes = if (isNew) 1 else 1 + checkNotNull(previous).bytes
                before + if (isNew) {
                    3
                } else if (bytes == LONG_BYTES) {
                    2
                } else {
                    1
                }
            }
            MatrixMode.CAPITALS, MatrixMode.SMALL -> {
                val size = before + tripleBytes + if (isNew) 1 else 0
                if (place + 2 >= text.size && roomLeft(size + plainSize(text, text.size, place)) > 0) size + 1 else size
            }
            MatrixMode.EDI -> {
                val size = before + 2 + if (isNew) 1 else 0
                val rest = plainSize(text, text.size, place)
                if (place + 2 >= text.size && (rest == 2 || roomLeft(size + rest) > 0)) size + 1 else size
            }
            MatrixMode.SIX_BIT -> (before + 3 + if (isNew) 1 else 0).also { size ->
                val rest = plainSize(text, text.size, place)
                if (length < 4 || (rest > 0 && roomLeft(size + rest) <= 2 - rest)) endMode = MatrixMode.PLAIN
            }
        }
        val index = at(place, endMode)
        if (best[index].let { it == null || it.size > size }) best[index] = Step(mode, endMode, length, size, bytes, previous)
    }

    private companion object {
        const val LONG_BYTES = 250
    }
}
