package dittotrace.routing

/** Remembers a number for each pair of numbers. It forgets all when it holds too many. */
internal class PairMemo {
    private var keys = LongArray(FIRST)
    private var values = IntArray(FIRST)
    private var size = 0

    inline fun get(key: Long, make: () -> Int): Int {
        val place = placeOf(key)
        if (keys[place] == key) return values[place]
        return make().also { put(key, it) }
    }

    private fun placeOf(key: Long): Int {
        var place = ((key * SPREAD) ushr HIGH).toInt() and (keys.size - 1)
        while (keys[place] != 0L && keys[place] != key) place = (place + 1) and (keys.size - 1)
        return place
    }

    fun put(key: Long, value: Int) {
        if (size * 2 >= keys.size) grow()
        val place = placeOf(key)
        if (keys[place] == 0L) size++
        keys[place] = key
        values[place] = value
    }

    private fun grow() {
        val oldKeys = keys
        val oldValues = values
        val isFull = keys.size >= MOST
        keys = LongArray(if (isFull) FIRST else keys.size * 2)
        values = IntArray(keys.size)
        size = 0
        if (!isFull) for (i in oldKeys.indices) if (oldKeys[i] != 0L) put(oldKeys[i], oldValues[i])
    }

    private companion object {
        const val FIRST = 1 shl 10
        const val MOST = 1 shl 21
        const val HIGH = 32
        const val SPREAD = -0x61c8864680b583ebL
    }
}
