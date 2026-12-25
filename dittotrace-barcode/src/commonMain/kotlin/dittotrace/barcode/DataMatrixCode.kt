package dittotrace.barcode

/** A square or oblong code with a solid line along two of its sides. */
fun dataMatrixCode(text: String): Code {
    if (text.isEmpty()) return Code.Refused(Code.Reason.EMPTY)
    val bytes = text.utf8Bytes()
    if (bytes.size > MOST_CHARACTERS) return Code.Refused(Code.Reason.TOO_LONG)
    val written = MatrixText(bytes, if (text.isAscii) null else UTF8_CHARSET).written()
    if (written.size > MATRIX_SIZES.last().dataBytes) return Code.Refused(Code.Reason.TOO_LONG)
    val size = matrixSizeFor(written.size)
    return drawn(size, withChecks(padded(written, size.dataBytes), size))
}

private const val MOST_CHARACTERS = 3116

/** A size of code: it is of fields with marks of their own around, and its data in blocks with checks for each. */
internal class MatrixSize(private val sides: Sides, private val part: Sides, val dataBytes: Int, blockBytes: Int, val checkBytes: Int) {
    val width: Int get() = sides.width
    val height: Int get() = sides.height
    val fieldWidth: Int get() = part.width
    val fieldHeight: Int get() = part.height
    val blocks: Int = (dataBytes + 2) / blockBytes
}

internal class Sides(val width: Int, val height: Int)

/** The smallest size with room for [count] bytes, or the largest there is. */
internal fun matrixSizeFor(count: Int): MatrixSize {
    for (size in MATRIX_SIZES) if (size.dataBytes >= count) return size
    return MATRIX_SIZES.last()
}

/** Fills up to [size] bytes, with values that change from place to place. */
private fun padded(bytes: IntArray, size: Int): IntArray {
    val data = bytes.copyOf(size)
    if (bytes.size < size) data[bytes.size] = PAD
    for (i in bytes.size + 1 until size) {
        val value = PAD + SPREAD * (i + 1) % PAD_CYCLE + 1
        data[i] = if (value > HIGHEST_PAD) value - HIGHEST_PAD else value
    }
    return data
}

private const val PAD = 129
private const val PAD_CYCLE = 253
private const val HIGHEST_PAD = 254

/** What the place of a byte is multiplied by for the value that hides it. */
internal const val SPREAD = 149

private fun withChecks(data: IntArray, size: MatrixSize): IntArray {
    val blocks = size.blocks
    val coder = ReedSolomon(MATRIX_POLYNOMIAL, size.checkBytes, 1)
    val all = data.copyOf(data.size + blocks * size.checkBytes)
    for (block in 0 until blocks) {
        val own = IntArray((data.size - block + blocks - 1) / blocks) { data[block + it * blocks] }
        // In the largest size the last two blocks are shorter than the others, and the checks start with theirs.
        val place = (block + blocks - data.size % blocks) % blocks
        coder.checkBytes(own).forEachIndexed { i, check -> all[data.size + place + i * blocks] = check }
    }
    return all
}

private fun drawn(size: MatrixSize, bytes: IntArray): Modules {
    val modules = Modules(size.width, size.height)
    for (y in 0 until size.height) {
        for (x in 0 until size.width) {
            val inX = x % size.fieldWidth
            val inY = y % size.fieldHeight
            modules[x, y] = when {
                inX == 0 || inY == size.fieldHeight - 1 -> true
                inY == 0 -> inX % 2 == 0
                inX == size.fieldWidth - 1 -> inY % 2 == 1
                else -> false
            }
        }
    }
    val columns = size.width - 2 * (size.width / size.fieldWidth)
    val rows = size.height - 2 * (size.height / size.fieldHeight)
    val places = MatrixPlaces(columns, rows).find()
    for (row in 0 until rows) {
        for (column in 0 until columns) {
            val place = places[row * columns + column]
            val isDark = place == MatrixPlaces.DARK || (place >= BYTE && bytes[place / BYTE - 1] shr place % BYTE and 1 != 0)
            if (isDark) modules[1 + column + 2 * (column / (size.fieldWidth - 2)), 1 + row + 2 * (row / (size.fieldHeight - 2))] = true
        }
    }
    return modules
}

/** Finds which bit of which byte each module shows: eight times the number of the byte from 1, and the bit. */
private class MatrixPlaces(private val columns: Int, private val rows: Int) {
    private val places = IntArray(columns * rows)
    private var byte = 1

    fun find(): IntArray {
        var row = FIRST_ROW
        var column = 0
        do {
            corner(row, column)
            do {
                if (row < rows && column >= 0 && isFree(row, column)) block(row, column)
                row -= 2
                column += 2
            } while (row >= 0 && column < columns)
            row++
            column += LONG_STEP
            do {
                if (row >= 0 && column < columns && isFree(row, column)) block(row, column)
                row += 2
                column -= 2
            } while (row < rows && column >= 0)
            row += LONG_STEP
            column++
        } while (row < rows || column < columns)
        if (isFree(rows - 1, columns - 1)) {
            places[rows * columns - 1] = DARK
            places[rows * columns - columns - 2] = DARK
        }
        return places
    }

    private fun isFree(row: Int, column: Int) = places[row * columns + column] == 0

    private fun set(row: Int, column: Int, bit: Int) {
        var y = row
        var x = column
        if (y < 0) {
            y += rows
            x += wrapped(rows)
        }
        if (x < 0) {
            x += columns
            y += wrapped(columns)
        }
        if (y >= rows) y -= rows
        places[y * columns + x] = byte * BYTE + bit
    }

    /** How far a shape that leaves one side of a code moves along the other, whose length is [size]. */
    private fun wrapped(size: Int): Int = BYTE / 2 - (size + BYTE / 2) % BYTE

    /** Puts a byte in the L of eight modules whose lowest bit is at [row], [column]: two of them above two rows of three. */
    private fun block(row: Int, column: Int) {
        for (bit in 0 until BYTE) set(row - bit / WIDTH, column - (bit + bit / (2 * WIDTH)) % WIDTH, bit)
        byte++
    }

    /** Puts a byte in modules around the corners where the usual shape of one does not fit. */
    private fun corner(row: Int, column: Int) {
        if (column == 0 && row == rows) put(LOW_CORNER)
        if (column == 0 && row == rows - 2 && columns % HALF != 0) put(FLAT_CORNER)
        if (column == 0 && row == rows - 2 && columns % BYTE == HALF) put(TALL_CORNER)
        if (column == 2 && row == rows + HALF && columns % BYTE == 0) put(SPLIT_CORNER)
    }

    /** Puts a byte in the given rows and columns, from its highest bit on. Negative numbers count from the end. */
    private fun put(modules: List<Pair<Int, Int>>) {
        modules.forEachIndexed { index, (row, column) ->
            set(if (row < 0) rows + row else row, if (column < 0) columns + column else column, BYTE - 1 - index)
        }
        byte++
    }

    companion object {
        /** A module that shows no bit and is dark. */
        const val DARK = 1
        private const val FIRST_ROW = 4
        private const val LONG_STEP = 3
        private const val WIDTH = 3
        private const val HALF = 4
        private val LOW_CORNER = listOf(-1 to 0, -1 to 1, -1 to 2, 0 to -2, 0 to -1, 1 to -1, 2 to -1, 3 to -1)
        private val FLAT_CORNER = listOf(-3 to 0, -2 to 0, -1 to 0, 0 to -4, 0 to -3, 0 to -2, 0 to -1, 1 to -1)
        private val TALL_CORNER = listOf(-3 to 0, -2 to 0, -1 to 0, 0 to -2, 0 to -1, 1 to -1, 2 to -1, 3 to -1)
        private val SPLIT_CORNER = listOf(-1 to 0, -1 to -1, 0 to -3, 0 to -2, 0 to -1, 1 to -3, 1 to -2, 1 to -1)
    }
}

private const val MATRIX_POLYNOMIAL = 0x12d

private val MATRIX_SIZES: List<MatrixSize> = listOf(
    MatrixSize(Sides(10, 10), Sides(10, 10), 3, 3, 5),
    MatrixSize(Sides(12, 12), Sides(12, 12), 5, 5, 7),
    MatrixSize(Sides(18, 8), Sides(18, 8), 5, 5, 7),
    MatrixSize(Sides(14, 14), Sides(14, 14), 8, 8, 10),
    MatrixSize(Sides(32, 8), Sides(16, 8), 10, 10, 11),
    MatrixSize(Sides(16, 16), Sides(16, 16), 12, 12, 12),
    MatrixSize(Sides(26, 12), Sides(26, 12), 16, 16, 14),
    MatrixSize(Sides(18, 18), Sides(18, 18), 18, 18, 14),
    MatrixSize(Sides(20, 20), Sides(20, 20), 22, 22, 18),
    MatrixSize(Sides(36, 12), Sides(18, 12), 22, 22, 18),
    MatrixSize(Sides(22, 22), Sides(22, 22), 30, 30, 20),
    MatrixSize(Sides(36, 16), Sides(18, 16), 32, 32, 24),
    MatrixSize(Sides(24, 24), Sides(24, 24), 36, 36, 24),
    MatrixSize(Sides(26, 26), Sides(26, 26), 44, 44, 28),
    MatrixSize(Sides(48, 16), Sides(24, 16), 49, 49, 28),
    MatrixSize(Sides(32, 32), Sides(16, 16), 62, 62, 36),
    MatrixSize(Sides(36, 36), Sides(18, 18), 86, 86, 42),
    MatrixSize(Sides(40, 40), Sides(20, 20), 114, 114, 48),
    MatrixSize(Sides(44, 44), Sides(22, 22), 144, 144, 56),
    MatrixSize(Sides(48, 48), Sides(24, 24), 174, 174, 68),
    MatrixSize(Sides(52, 52), Sides(26, 26), 204, 102, 42),
    MatrixSize(Sides(64, 64), Sides(16, 16), 280, 140, 56),
    MatrixSize(Sides(72, 72), Sides(18, 18), 368, 92, 36),
    MatrixSize(Sides(80, 80), Sides(20, 20), 456, 114, 48),
    MatrixSize(Sides(88, 88), Sides(22, 22), 576, 144, 56),
    MatrixSize(Sides(96, 96), Sides(24, 24), 696, 174, 68),
    MatrixSize(Sides(104, 104), Sides(26, 26), 816, 136, 56),
    MatrixSize(Sides(120, 120), Sides(20, 20), 1050, 175, 68),
    MatrixSize(Sides(132, 132), Sides(22, 22), 1304, 163, 62),
    MatrixSize(Sides(144, 144), Sides(24, 24), 1558, 156, 62),
)
