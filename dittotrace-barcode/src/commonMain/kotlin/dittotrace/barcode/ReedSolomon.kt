package dittotrace.barcode

/** Makes the [count] check bytes of blocks, over the field of 256 elements that [polynomial] makes. */
internal class ReedSolomon(polynomial: Int, private val count: Int, firstRoot: Int) {
    private val logarithms = IntArray(FIELD)
    private val powers = IntArray(FIELD - 1)

    /** The logarithms of the factors of the generator, the highest power first and without its own factor of 1. */
    private val generator: IntArray

    init {
        var element = 1
        for (power in 0 until FIELD - 1) {
            powers[power] = element
            logarithms[element] = power
            element = element shl 1
            if (element >= FIELD) element = element xor polynomial
        }
        val factors = IntArray(count + 1)
        factors[count] = 1
        for (root in firstRoot until firstRoot + count) {
            for (i in 0 until count) factors[i] = factors[i + 1] xor times(factors[i], powers[root % (FIELD - 1)])
            factors[count] = times(factors[count], powers[root % (FIELD - 1)])
        }
        generator = factors.copyOfRange(1, count + 1)
    }

    private fun times(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else powers[(logarithms[a] + logarithms[b]) % (FIELD - 1)]

    fun checkBytes(data: IntArray): IntArray {
        val rest = IntArray(count)
        for (byte in data) {
            val factor = byte xor rest[0]
            rest.copyInto(rest, 0, 1, count)
            rest[count - 1] = 0
            for (i in 0 until count) rest[i] = rest[i] xor times(generator[i], factor)
        }
        return rest
    }

    private companion object {
        const val FIELD = 256
    }
}
