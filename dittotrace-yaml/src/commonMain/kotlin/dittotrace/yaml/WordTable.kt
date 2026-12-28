package dittotrace.yaml

/** Makes texts of parts of [bytes]. Short ones that come again and again are made once. */
internal class WordTable(private val bytes: ByteArray) {
    private val known = arrayOfNulls<String>(ROOM)

    /** The text from [from] to [to]. */
    operator fun get(from: Int, to: Int): String {
        if (to - from > LONGEST) return bytes.decodeToString(from, to)
        var hash = to - from
        for (i in from until to) hash = hash * HASH_FACTOR + bytes[i]
        val place = (hash xor (hash ushr HASH_SHIFT)) and (ROOM - 1)
        val word = known[place]
        if (word != null && word.length == to - from && word.indices.all { word[it].code == bytes[from + it].toInt() }) return word
        return bytes.decodeToString(from, to).also { known[place] = it }
    }

    private companion object {
        const val ROOM = 1024
        const val LONGEST = 40
        const val HASH_FACTOR = 31
        const val HASH_SHIFT = 15
    }
}
