package dittotrace.barcode

/** The modules of a QR code under way, and which of them are not for the text. */
internal class QrGrid(val size: Int) {
    val dark = BooleanArray(size * size)
    private val taken = BooleanArray(size * size)

    fun isTaken(x: Int, y: Int): Boolean = taken[y * size + x]

    /** Sets a module that is not for the text. */
    fun take(x: Int, y: Int, isDark: Boolean = false) {
        dark[y * size + x] = isDark
        taken[y * size + x] = true
    }

    /** Lines of dark and light modules by turns, from [along] in both directions. */
    fun drawTiming(along: Int) {
        for (i in 0 until size) {
            take(i, along, i % 2 == 0)
            take(along, i, i % 2 == 0)
        }
    }

    /** The mark of a corner around [x], [y], with the light border it needs. */
    fun drawFinder(x: Int, y: Int) {
        for (dy in -4..4) {
            for (dx in -4..4) {
                val ring = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                if (x + dx in 0 until size && y + dy in 0 until size) take(x + dx, y + dy, ring != 2 && ring != 4)
            }
        }
    }

    fun drawAlignment(x: Int, y: Int) {
        for (dy in -2..2) for (dx in -2..2) take(x + dx, y + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
    }

    /**
     * Puts [count] bits in the free modules of columns two by two, up and down by turns, from the right. The column
     * [skipped] is not counted, and rows start at [top].
     */
    fun fill(count: Int, skipped: Int, top: Int, bit: (Int) -> Boolean) {
        var i = 0
        var isUp = true
        var right = size - 1
        while (right > 0) {
            if (right == skipped) right--
            for (step in top until size) {
                val y = if (isUp) size - 1 - (step - top) else step
                for (x in right downTo right - 1) {
                    if (!isTaken(x, y) && i < count) dark[y * size + x] = bit(i++)
                }
            }
            isUp = !isUp
            right -= 2
        }
    }

    /** Turns the free modules over where [mask] says so. */
    fun turnOver(mask: (x: Int, y: Int) -> Boolean) {
        for (y in 0 until size) for (x in 0 until size) if (!isTaken(x, y) && mask(x, y)) dark[y * size + x] = !dark[y * size + x]
    }

    fun modules(): Modules = Modules(size, size).also { modules ->
        for (y in 0 until size) for (x in 0 until size) modules[x, y] = dark[y * size + x]
    }
}

/** The patterns that keep codes from having large plain parts. */
internal val QR_MASKS: List<(x: Int, y: Int) -> Boolean> = listOf(
    { x, y -> (x + y) % 2 == 0 },
    { _, y -> y % 2 == 0 },
    { x, _ -> x % 3 == 0 },
    { x, y -> (x + y) % 3 == 0 },
    { x, y -> (y / 2 + x / 3) % 2 == 0 },
    { x, y -> x * y % 6 == 0 },
    { x, y -> (x * y % 2 + x * y % 3) % 2 == 0 },
    { x, y -> ((x + y) % 2 + x * y % 3) % 2 == 0 },
)

/** [value] with the check bits after it that [generator], of [checkBits] + 1 bits, makes. */
internal fun withCheckBits(value: Int, generator: Int, checkBits: Int): Int {
    var rest = value shl checkBits
    for (bit in 31 downTo checkBits) if (rest ushr bit and 1 != 0) rest = rest xor (generator shl bit - checkBits)
    return value shl checkBits or rest
}

internal const val FORMAT_GENERATOR = 0x537
internal const val FORMAT_CHECK_BITS = 10
internal const val QR_POLYNOMIAL = 0x11d
