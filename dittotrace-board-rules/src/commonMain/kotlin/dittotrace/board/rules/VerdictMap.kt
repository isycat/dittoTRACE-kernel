package dittotrace.board.rules

/** Verdicts by a number, in one array, since they are asked for millions of times. */
internal class VerdictMap {
    private var keys = LongArray(FIRST_SIZE)
    private var values = arrayOfNulls<Verdict>(FIRST_SIZE)
    private var size = 0

    operator fun get(key: Long): Verdict? = values[find(key)]

    operator fun set(key: Long, value: Verdict) {
        if (size * 2 >= keys.size) grow()
        val at = find(key)
        if (values[at] == null) size++
        keys[at] = key
        values[at] = value
    }

    private fun find(key: Long): Int {
        val mixed = key * MIX
        var at = (mixed xor (mixed ushr HALF)).toInt() and (keys.size - 1)
        while (values[at] != null && keys[at] != key) at = (at + 1) and (keys.size - 1)
        return at
    }

    private fun grow() {
        val oldKeys = keys
        val oldValues = values
        keys = LongArray(oldKeys.size * 2)
        values = arrayOfNulls(oldKeys.size * 2)
        for (i in oldKeys.indices) {
            val at = find(oldKeys[i])
            if (oldValues[i] == null) continue
            keys[at] = oldKeys[i]
            values[at] = oldValues[i]
        }
    }

    private companion object {
        const val FIRST_SIZE = 64
        const val MIX = -7046029254386353131L
        const val HALF = 32
    }
}
