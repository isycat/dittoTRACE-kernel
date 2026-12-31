package dittotrace.barcode

/** How data matrix codes write characters. All but the first two and [BYTES] write three or four of them in fewer bytes. */
private enum class MatrixMode {
    PLAIN,
    CAPITALS,
    SMALL,
    EDI,
    SIX_BIT,
    BYTES,
    ;

    /** The byte that changes to this mode. */
    val latch: Int get() = LATCHES[ordinal]

    val isTriple: Boolean get() = this == CAPITALS || this == SMALL

    /** Whether it takes a byte to change from this mode back to [PLAIN]. */
    val hasEnd: Boolean get() = this != PLAIN && this != BYTES
}

private val LATCHES = intArrayOf(254, 230, 239, 238, 240, 231)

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
                waiting += text[i] and SIX_BITS
                if (waiting.size >= SIX_BIT_GROUP) writeSixBits(isEnd = false)
            }
            MatrixMode.BYTES -> out += text[i]
        }
        return 1
    }

    private fun writePlain(i: Int): Int {
        if (i + 1 < end && text[i].isDigit && text[i + 1].isDigit) {
            out += (text[i] - '0'.code) * TEN + text[i + 1] - '0'.code + TWO_DIGITS
            return 2
        }
        if (text[i] >= ASCII_END) out += HIGH
        out += text[i] % ASCII_END + 1
        return 1
    }

    private fun writeTriples() {
        while (waiting.size >= TRIPLE) {
            val value = (0 until TRIPLE).fold(0) { sum, _ -> sum * TRIPLE_BASE + waiting.removeFirst() } + 1
            out += value shr BYTE
            out += value and HIGHEST_BYTE
        }
    }

    private fun writeSixBits(isEnd: Boolean) {
        while (waiting.size >= SIX_BIT_GROUP || (isEnd && waiting.isNotEmpty())) {
            val count = minOf(waiting.size, SIX_BIT_BYTES)
            val value = (0 until SIX_BIT_GROUP).fold(0) { sum, _ -> sum * (SIX_BITS + 1) + (waiting.removeFirstOrNull() ?: 0) }
            for (byte in 0 until count) out += value shr 2 * BYTE - byte * BYTE and HIGHEST_BYTE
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
        for (i in bytesStart until out.size) out[i] = out[i] + SPREAD * (i + 1) % HIGHEST_BYTE + 1 and HIGHEST_BYTE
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
                while (i > start && open % TRIPLE != 0) {
                    val count = tripleValues(text[--i], mode).size
                    values += count
                    open -= count
                }
                repeat(values / TRIPLE * 2) { out.removeAt(out.lastIndex) }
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
    if (character >= ASCII_END) return HIGH_VALUES + tripleValues(character - ASCII_END, mode)
    val letters = if (mode == MatrixMode.CAPITALS) CAPITALS else SMALL
    return when (character) {
        ' '.code -> listOf(SPACE_VALUE)
        in '0'.code..'9'.code -> listOf(character - '0'.code + FIRST_DIGIT)
        in letters -> listOf(character - letters.first + FIRST_LETTER)
        in 0 until ' '.code -> listOf(0, character)
        in '!'.code..'/'.code -> listOf(1, character - '!'.code)
        in ':'.code..'@'.code -> listOf(1, character - ':'.code + FIRST_AFTER_DIGITS)
        in '['.code..'_'.code -> listOf(1, character - '['.code + FIRST_AFTER_LETTERS)
        // What is left are the letters of the other case, and the signs around the small ones.
        in CAPITALS -> listOf(2, character - CAPITALS.first + 1)
        else -> listOf(2, character - '`'.code)
    }
}

private val HIGH_VALUES = listOf(1, 30)
private const val SPACE_VALUE = 3
private const val FIRST_DIGIT = 4
private const val FIRST_LETTER = 14
private const val FIRST_AFTER_DIGITS = 15
private const val FIRST_AFTER_LETTERS = 22

private const val EDI_SIGNS = "\r*> "

private fun ediValue(character: Int): Int = when (character) {
    in '0'.code..'9'.code -> character - '0'.code + FIRST_DIGIT
    in CAPITALS -> character - CAPITALS.first + FIRST_LETTER
    else -> EDI_SIGNS.indexOf(character.toChar())
}

private fun isEdi(character: Int) = character.isDigit || character in CAPITALS || character.toChar() in EDI_SIGNS

private fun isSixBit(character: Int) = character in ' '.code..'^'.code

/** How many bytes the characters from [from] take in plain where that is one or two, and 0 otherwise. */
private fun plainSize(text: IntArray, end: Int, from: Int): Int {
    if (end - from !in 1..LONGEST_IN_TWO || (from until end).any { text[it] >= ASCII_END }) return 0
    var size = 0
    var i = from
    while (i < end) {
        val isPair = i + 1 < end && text[i].isDigit && text[i + 1].isDigit
        size++
        i += if (isPair) 2 else 1
    }
    return if (size <= 2) size else 0
}

/** Two bytes hold at most four digits. */
private const val LONGEST_IN_TWO = 4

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
            if (from + 2 < text.size && (0..2).all { isEdi(text[from + it]) }) add(MatrixMode.EDI, from, TRIPLE, previous)
            add(MatrixMode.BYTES, from, 1, previous)
        }
        var length = 0
        while (length < SIX_BIT_GROUP && from + length < text.size && isSixBit(text[from + length])) {
            length++
            if (length > 1) add(MatrixMode.SIX_BIT, from, length, previous)
        }
    }

    /** Adds the step over the fewest characters whose values fill whole bytes. */
    private fun addTriples(mode: MatrixMode, from: Int, previous: Step?) {
        var values = 0
        for (i in from until text.size) {
            values += tripleCount(text[i], mode)
            if (values % TRIPLE == 0 || (values % TRIPLE == 2 && i == text.lastIndex)) {
                add(mode, from, i - from + 1, previous, (values + 2) / TRIPLE * 2)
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
        val before = (previous?.size ?: 0) + if (isNew && last.hasEnd) 1 else 0
        val place = from + length
        val bytes = if (mode != MatrixMode.BYTES) {
            0
        } else if (isNew || previous == null) {
            1
        } else {
            previous.bytes + 1
        }
        val size = before + (if (isNew && mode != MatrixMode.PLAIN) 1 else 0) + when (mode) {
            MatrixMode.PLAIN -> if (text[from] >= ASCII_END) 2 else 1
            MatrixMode.BYTES -> if (isNew || bytes == LONG_BYTES) 2 else 1
            MatrixMode.CAPITALS, MatrixMode.SMALL -> tripleBytes
            MatrixMode.EDI -> 2
            MatrixMode.SIX_BIT -> SIX_BIT_BYTES
        }
        val endMode = modeAfter(mode, size, length, place)
        val index = at(place, endMode)
        val whole = size + endSize(mode, size, place)
        keep(index, Step(mode, endMode, length, whole, bytes, previous))
    }

    private fun keep(index: Int, step: Step) {
        if (best[index].let { it == null || it.size > step.size }) best[index] = step
    }

    /** The mode at [place] after a step: the end of the text and groups that are not full leave six bits. */
    private fun modeAfter(mode: MatrixMode, size: Int, length: Int, place: Int): MatrixMode {
        if (mode != MatrixMode.SIX_BIT) return mode
        val rest = plainSize(text, text.size, place)
        return if (length < SIX_BIT_GROUP || (rest > 0 && roomLeft(size + rest) <= 2 - rest)) MatrixMode.PLAIN else mode
    }

    /** The byte that ends a mode of triples near the end of the text, where the code has room after it. */
    private fun endSize(mode: MatrixMode, size: Int, place: Int): Int {
        if (!(mode.isTriple || mode == MatrixMode.EDI) || place + 2 < text.size) return 0
        val rest = plainSize(text, text.size, place)
        return if ((mode == MatrixMode.EDI && rest == 2) || roomLeft(size + rest) > 0) 1 else 0
    }
}

/** From here on, the count of characters written as bytes takes two bytes. */
private const val LONG_BYTES = 250
private const val TRIPLE = 3
private const val TRIPLE_BASE = 40
private const val SIX_BITS = 0x3f
private const val SIX_BIT_GROUP = 4
private const val SIX_BIT_BYTES = 3
