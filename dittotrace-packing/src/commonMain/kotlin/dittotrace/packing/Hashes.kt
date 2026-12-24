package dittotrace.packing

/** The 128 bit MurmurHash3 of data with a [seed], in the variant for 64 bit machines, as 32 hexadecimal digits. */
fun murmurHash(data: ByteArray, seed: Int): String = Murmur(seed).of(data, data.size % Murmur.BLOCK, 0).toString()

/** The same hash as two numbers. */
fun murmurHash128(data: ByteArray, seed: Int): Pair<Long, Long> =
    Murmur(seed).of(data, data.size % Murmur.BLOCK, 0).let { it.first to it.second }

/** The hash as KiCad worked it out at first, which pads the end of the data with up to four zeros and counts them in. */
fun firstMurmurHash(data: ByteArray, seed: Int): String {
    val rest = data.size % Murmur.BLOCK
    return Murmur(seed).of(data, rest, if (rest == 0) 0 else Int.SIZE_BYTES - rest % Int.SIZE_BYTES).toString()
}

private class Murmur(seed: Int) {
    var first = seed.toLong() and 0xFFFFFFFFL
        private set
    var second = first
        private set

    fun of(data: ByteArray, rest: Int, padding: Int): Murmur {
        val whole = data.size - rest
        for (at in 0 until whole step BLOCK) block(long(data, at, Long.SIZE_BYTES), long(data, at + Long.SIZE_BYTES, Long.SIZE_BYTES))
        if (rest + padding < BLOCK) end(data, whole, rest, rest + padding)
        val length = (data.size + padding).toLong() and 0xFFFFFFFFL
        first = first xor length
        second = second xor length
        first += second
        second += first
        first = mixed(first)
        second = mixed(second)
        first += second
        second += first
        return this
    }

    override fun toString(): String = (hex(first) + hex(second)).uppercase()

    private fun long(data: ByteArray, at: Int, count: Int): Long {
        var value = 0L
        for (k in count - 1 downTo 0) value = (value shl Byte.SIZE_BITS) or (data[at + k].toLong() and 0xFF)
        return value
    }

    private fun block(a: Long, b: Long) {
        first = first xor scrambledFirst(a)
        first = (first.rotateLeft(27) + second) * 5 + 0x52dce729
        second = second xor scrambledSecond(b)
        second = (second.rotateLeft(31) + first) * 5 + 0x38495ab5
    }

    private fun end(data: ByteArray, at: Int, rest: Int, padded: Int) {
        if (padded >
            Long.SIZE_BYTES
        ) {
            second = second xor scrambledSecond(long(data, at + Long.SIZE_BYTES, maxOf(rest - Long.SIZE_BYTES, 0)))
        }
        if (padded > 0) first = first xor scrambledFirst(long(data, at, minOf(rest, Long.SIZE_BYTES)))
    }

    private fun scrambledFirst(a: Long) = (a * FIRST).rotateLeft(31) * SECOND

    private fun scrambledSecond(b: Long) = (b * SECOND).rotateLeft(33) * FIRST

    private fun mixed(value: Long): Long {
        var k = value xor (value ushr 33)
        k *= -0xae502812aa7333L
        k = k xor (k ushr 33)
        k *= -0x3b314601e57a13adL
        return k xor (k ushr 33)
    }

    companion object {
        const val BLOCK = 16
        private const val FIRST = -0x783c846eeebdac2bL
        private const val SECOND = 0x4cf5ad432745937fL

        private fun hex(value: Long) = value.toULong().toString(16).padStart(16, '0')
    }
}

/** The SHA-256 of [data], as 64 hexadecimal digits. */
fun sha256(data: ByteArray): String {
    val length = (data.size + 1 + Long.SIZE_BYTES + SHA_BLOCK - 1) / SHA_BLOCK * SHA_BLOCK
    val padded = data.copyOf(length)
    padded[data.size] = 0x80.toByte()
    val bits = data.size.toLong() * Byte.SIZE_BITS
    for (k in 0 until Long.SIZE_BYTES) padded[length - 1 - k] = (bits ushr (k * Byte.SIZE_BITS)).toByte()
    val state = SHA_START.copyOf()
    val words = IntArray(SHA_ROUNDS.size)
    for (at in 0 until length step SHA_BLOCK) shaBlock(padded, at, words, state)
    return state.joinToString("") { it.toUInt().toString(16).padStart(8, '0') }
}

private fun shaBlock(data: ByteArray, at: Int, words: IntArray, state: IntArray) {
    for (i in 0 until 16) words[i] = (0 until 4).fold(0) { word, k -> (word shl 8) or (data[at + i * 4 + k].toInt() and 0xFF) }
    for (i in 16 until words.size) {
        val a = words[i - 15]
        val b = words[i - 2]
        val left = a.rotateRight(7) xor a.rotateRight(18) xor (a ushr 3)
        val right = b.rotateRight(17) xor b.rotateRight(19) xor (b ushr 10)
        words[i] = words[i - 16] + left + words[i - 7] + right
    }
    val v = state.copyOf()
    for (i in words.indices) {
        val left = v[4].rotateRight(6) xor v[4].rotateRight(11) xor v[4].rotateRight(25)
        val choice = (v[4] and v[5]) xor (v[4].inv() and v[6])
        val t = v[7] + left + choice + SHA_ROUNDS[i] + words[i]
        val right = v[0].rotateRight(2) xor v[0].rotateRight(13) xor v[0].rotateRight(22)
        val majority = (v[0] and v[1]) xor (v[0] and v[2]) xor (v[1] and v[2])
        v.copyInto(v, 1, 0, 7)
        v[4] += t
        v[0] = t + right + majority
    }
    for (i in state.indices) state[i] += v[i]
}

private const val SHA_BLOCK = 64

/** The first bits after the point of the square roots of the first primes. */
private val SHA_START = intArrayOf(
    1779033703,
    -1150833019,
    1013904242,
    -1521486534,
    1359893119,
    -1694144372,
    528734635,
    1541459225,
)

/** The first bits after the point of the cube roots of the first primes. */
private val SHA_ROUNDS = intArrayOf(
    1116352408, 1899447441, -1245643825, -373957723, 961987163, 1508970993, -1841331548, -1424204075,
    -670586216, 310598401, 607225278, 1426881987, 1925078388, -2132889090, -1680079193, -1046744716,
    -459576895, -272742522, 264347078, 604807628, 770255983, 1249150122, 1555081692, 1996064986,
    -1740746414, -1473132947, -1341970488, -1084653625, -958395405, -710438585, 113926993, 338241895,
    666307205, 773529912, 1294757372, 1396182291, 1695183700, 1986661051, -2117940946, -1838011259,
    -1564481375, -1474664885, -1035236496, -949202525, -778901479, -694614492, -200395387, 275423344,
    430227734, 506948616, 659060556, 883997877, 958139571, 1322822218, 1537002063, 1747873779,
    1955562222, 2024104815, -2067236844, -1933114872, -1866530822, -1538233109, -1090935817, -965641998,
)
