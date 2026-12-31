package dittotrace.geometry

/** A growing list of whole numbers in one array. */
class IntList(capacity: Int = DEFAULT_CAPACITY) {
    internal var items = IntArray(capacity)

    var size: Int = 0
        private set

    val indices: IntRange get() = 0 until size

    fun isEmpty(): Boolean = size == 0
    fun isNotEmpty(): Boolean = size != 0

    operator fun get(index: Int): Int = items[index]

    operator fun set(index: Int, value: Int) {
        items[index] = value
    }

    fun add(value: Int) {
        if (size == items.size) grow()
        items[size++] = value
    }

    private fun grow() {
        items = items.copyOf(maxOf(DEFAULT_CAPACITY, size * 2))
    }

    fun removeLast(): Int = items[--size]

    /** Keeps the first [newSize] values. */
    fun truncate(newSize: Int) {
        size = newSize
    }

    fun clear() {
        size = 0
    }

    inline fun forEach(action: (Int) -> Unit) {
        for (i in 0 until size) action(get(i))
    }

    fun toIntArray(): IntArray = items.copyOf(size)

    private companion object {
        const val DEFAULT_CAPACITY = 8
    }
}

/** Sorts the first [count] of these indices by their [keys]. Indices with equal keys keep their order. */
fun IntArray.sortByKeys(keys: LongArray, count: Int = size) {
    var from = 0
    while (from < count) {
        insertionSort(keys, from, minOf(from + RUN, count))
        from += RUN
    }
    if (count > RUN) mergeRuns(keys, count)
}

private fun IntArray.mergeRuns(keys: LongArray, count: Int) {
    var source = this
    var target = IntArray(count)
    var width = RUN
    val runs = RunMerger(keys, count)
    while (width < count) {
        for (from in 0 until count step 2 * width) {
            runs.merge(source, target, from, width)
        }
        source = target.also { target = source }
        width *= 2
    }
    if (source !== this) source.copyInto(this, 0, 0, count)
}

private fun IntArray.insertionSort(keys: LongArray, from: Int, to: Int) {
    for (i in from + 1 until to) {
        val item = this[i]
        val key = keys[item]
        var k = i
        while (k > from && keys[this[k - 1]] > key) {
            this[k] = this[k - 1]
            k--
        }
        this[k] = item
    }
}

private class RunMerger(private val keys: LongArray, private val count: Int) {
    /** Merges two sorted runs of up to [width] indices each. */
    fun merge(source: IntArray, target: IntArray, from: Int, width: Int) {
        val middle = minOf(from + width, count)
        val to = minOf(from + 2 * width, count)
        var left = from
        var right = middle
        for (i in from until to) {
            target[i] = if (left < middle && (right >= to || keys[source[left]] <= keys[source[right]])) source[left++] else source[right++]
        }
    }
}

private const val RUN = 16

inline fun IntList.all(test: (Int) -> Boolean): Boolean {
    for (i in 0 until size) if (!test(get(i))) return false
    return true
}

fun IntList.first(): Int = items[0]

fun IntList.last(): Int = items[size - 1]
