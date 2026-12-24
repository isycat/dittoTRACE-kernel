package dittotrace.syntax

/** The words a kind of file is written in. Each is known by its place in [words], found from its bytes with one hash. */
class Keywords(private val words: List<String>) {
    constructor(vararg words: String) : this(words.toList())

    private val spellings = Array(words.size) { words[it].encodeToByteArray() }
    private val mask = maxOf(words.size * 2, 1).takeHighestOneBit() * 2 - 1
    private val slots = IntArray(mask + 1) { NONE }.also { slots ->
        for (i in spellings.indices) {
            var slot = hash(spellings[i], 0, spellings[i].size) and mask
            while (slots[slot] != NONE) slot = (slot + 1) and mask
            slots[slot] = i
        }
    }

    operator fun get(keyword: Int): String = words[keyword]

    /** The keyword spelt by [bytes] from [start] to [end], or [NONE]. */
    fun find(bytes: ByteArray, start: Int, end: Int): Int {
        var slot = hash(bytes, start, end) and mask
        while (true) {
            val keyword = slots[slot]
            if (keyword == NONE || isSpelt(spellings[keyword], bytes, start, end)) return keyword
            slot = (slot + 1) and mask
        }
    }

    private fun isSpelt(spelling: ByteArray, bytes: ByteArray, start: Int, end: Int): Boolean {
        if (spelling.size != end - start) return false
        for (i in spelling.indices) if (spelling[i] != bytes[start + i]) return false
        return true
    }

    private fun hash(bytes: ByteArray, start: Int, end: Int): Int {
        var hash = end - start
        for (i in start until end) hash = hash * HASH_FACTOR + bytes[i]
        return hash xor (hash ushr HASH_FOLD)
    }

    companion object {
        const val NONE: Int = -1
        private const val HASH_FACTOR = 31
        private const val HASH_FOLD = 15
    }
}
