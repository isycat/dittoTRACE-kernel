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
internal class MatrixSize(
    val width: Int,
    val height: Int,
    val fieldWidth: Int,
    val fieldHeight: Int,
    val dataBytes: Int,
    val blockBytes: Int,
    val checkBytes: Int,
) {
    val blocks: Int get() = (dataBytes + 2) / blockBytes
}

/** The smallest size with room for [count] bytes, or the largest there is. */
internal fun matrixSizeFor(count: Int): MatrixSize {
    for (size in MATRIX_SIZES) if (size.dataBytes >= count) return size
    return MATRIX_SIZES.last()
}

/** Fills up to [size] bytes, with values that change from place to place. */
private fun padded(bytes: IntArray, size: Int): IntArray {
    val data = bytes.copyOf(size)
    for (i in bytes.size until size) {
        data[i] = if (i == bytes.size) PAD else (PAD + (149 * (i + 1)) % 253 + 1).let { if (it > 254) it - 254 else it }
    }
    return data
}

private const val PAD = 129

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
        var row = 4
        var column = 0
        do {
            corner(row, column)
            do {
                if (row < rows && column >= 0 && isFree(row, column)) block(row, column)
                row -= 2
                column += 2
            } while (row >= 0 && column < columns)
            row++
            column += 3
            do {
                if (row >= 0 && column < columns && isFree(row, column)) block(row, column)
                row += 2
                column -= 2
            } while (row < rows && column >= 0)
            row += 3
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
            x += 4 - (rows + 4) % 8
        }
        if (x < 0) {
            x += columns
            y += 4 - (columns + 4) % 8
        }
        if (y >= rows) y -= rows
        places[y * columns + x] = byte * BYTE + bit
    }

    /** Puts a byte in the L of eight modules whose lowest bit is at [row], [column]. */
    private fun block(row: Int, column: Int) {
        for (bit in 0 until BYTE) set(row - bit / 3, column - (bit + bit / 6) % 3, bit)
        byte++
    }

    /** Puts a byte in modules around the corners where the usual shape of one does not fit. */
    private fun corner(row: Int, column: Int) {
        if (column == 0 && row == rows) put(-1 to 0, -1 to 1, -1 to 2, 0 to -2, 0 to -1, 1 to -1, 2 to -1, 3 to -1)
        if (column == 0 && row == rows - 2 && columns % 4 != 0) put(-3 to 0, -2 to 0, -1 to 0, 0 to -4, 0 to -3, 0 to -2, 0 to -1, 1 to -1)
        if (column == 0 && row == rows - 2 && columns % 8 == 4) put(-3 to 0, -2 to 0, -1 to 0, 0 to -2, 0 to -1, 1 to -1, 2 to -1, 3 to -1)
        if (column == 2 && row == rows + 4 && columns % 8 == 0) {
            put(
                -1 to 0,
                -1 to -1,
                0 to -3,
                0 to -2,
                0 to -1,
                1 to -3,
                1 to -2,
                1 to -1,
            )
        }
    }

    /** Puts a byte in the given rows and columns, from its highest bit on. Negative numbers count from the end. */
    private fun put(vararg modules: Pair<Int, Int>) {
        modules.forEachIndexed { index, (row, column) ->
            set(if (row < 0) rows + row else row, if (column < 0) columns + column else column, BYTE - 1 - index)
        }
        byte++
    }

    companion object {
        /** A module that shows no bit and is dark. */
        const val DARK = 1
    }
}

private const val MATRIX_POLYNOMIAL = 0x12d

private val MATRIX_SIZES: List<MatrixSize> = listOf(
    MatrixSize(10, 10, 10, 10, 3, 3, 5),
    MatrixSize(12, 12, 12, 12, 5, 5, 7),
    MatrixSize(18, 8, 18, 8, 5, 5, 7),
    MatrixSize(14, 14, 14, 14, 8, 8, 10),
    MatrixSize(32, 8, 16, 8, 10, 10, 11),
    MatrixSize(16, 16, 16, 16, 12, 12, 12),
    MatrixSize(26, 12, 26, 12, 16, 16, 14),
    MatrixSize(18, 18, 18, 18, 18, 18, 14),
    MatrixSize(20, 20, 20, 20, 22, 22, 18),
    MatrixSize(36, 12, 18, 12, 22, 22, 18),
    MatrixSize(22, 22, 22, 22, 30, 30, 20),
    MatrixSize(36, 16, 18, 16, 32, 32, 24),
    MatrixSize(24, 24, 24, 24, 36, 36, 24),
    MatrixSize(26, 26, 26, 26, 44, 44, 28),
    MatrixSize(48, 16, 24, 16, 49, 49, 28),
    MatrixSize(32, 32, 16, 16, 62, 62, 36),
    MatrixSize(36, 36, 18, 18, 86, 86, 42),
    MatrixSize(40, 40, 20, 20, 114, 114, 48),
    MatrixSize(44, 44, 22, 22, 144, 144, 56),
    MatrixSize(48, 48, 24, 24, 174, 174, 68),
    MatrixSize(52, 52, 26, 26, 204, 102, 42),
    MatrixSize(64, 64, 16, 16, 280, 140, 56),
    MatrixSize(72, 72, 18, 18, 368, 92, 36),
    MatrixSize(80, 80, 20, 20, 456, 114, 48),
    MatrixSize(88, 88, 22, 22, 576, 144, 56),
    MatrixSize(96, 96, 24, 24, 696, 174, 68),
    MatrixSize(104, 104, 26, 26, 816, 136, 56),
    MatrixSize(120, 120, 20, 20, 1050, 175, 68),
    MatrixSize(132, 132, 22, 22, 1304, 163, 62),
    MatrixSize(144, 144, 24, 24, 1558, 156, 62),
)
