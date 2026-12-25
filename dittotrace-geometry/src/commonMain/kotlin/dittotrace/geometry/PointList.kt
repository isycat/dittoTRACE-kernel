package dittotrace.geometry

/** A growing list of points in one array, with no object for each point. */
class PointList(private var items: LongArray, size: Int) {
    constructor(capacity: Int = DEFAULT_CAPACITY) : this(LongArray(capacity), 0)

    var size: Int = size
        private set

    val indices: IntRange get() = 0 until size
    val lastIndex: Int get() = size - 1

    fun isEmpty(): Boolean = size == 0
    fun isNotEmpty(): Boolean = size != 0

    operator fun get(index: Int): Point {
        // The array has room past the last point, so its own check is not enough.
        if (index >= size) refuse(index)
        return Point(items[index])
    }

    operator fun set(index: Int, point: Point) {
        if (index >= size) refuse(index)
        items[index] = point.packed
    }

    /** Apart from its callers, so that they are small enough for the compiler to put in place of the calls. */
    private fun refuse(index: Int): Nothing = throw IndexOutOfBoundsException("point $index of $size")

    fun first(): Point = get(0)
    fun last(): Point = get(size - 1)

    fun add(point: Point) {
        ensureRoom(1)
        items[size++] = point.packed
    }

    fun addAll(other: PointList, from: Int = 0, to: Int = other.size) {
        ensureRoom(to - from)
        other.items.copyInto(items, size, from, to)
        size += to - from
    }

    fun insert(index: Int, point: Point) {
        ensureRoom(1)
        items.copyInto(items, index + 1, index, size)
        items[index] = point.packed
        size++
    }

    fun insertAll(index: Int, other: PointList, from: Int = 0, to: Int = other.size) {
        val count = to - from
        ensureRoom(count)
        items.copyInto(items, index + count, index, size)
        other.items.copyInto(items, index, from, to)
        size += count
    }

    fun removeLast() {
        size--
    }

    fun removeAt(index: Int) = removeRange(index, index + 1)

    fun removeRange(from: Int, to: Int) {
        items.copyInto(items, from, to, size)
        size -= to - from
    }

    /** Keeps the first [newSize] points. */
    fun truncate(newSize: Int) {
        size = newSize
    }

    fun clear() {
        size = 0
    }

    fun reverse() = items.reverse(0, size)

    /** Moves the first [count] points to the end. */
    fun rotateLeft(count: Int) {
        if (count == 0 || size == 0) return
        items.reverse(0, count)
        items.reverse(count, size)
        items.reverse(0, size)
    }

    fun copy(): PointList = PointList(items.copyOf(size), size)

    fun slice(from: Int, to: Int): PointList = PointList(items.copyOfRange(from, to), to - from)

    /** Sorts by x, then by y. */
    fun sort() {
        // Flipping the sign bit of y orders the packed words as the points are ordered.
        for (i in 0 until size) items[i] = items[i] xor Y_SIGN
        items.sort(0, size)
        for (i in 0 until size) items[i] = items[i] xor Y_SIGN
    }

    inline fun forEach(action: (Point) -> Unit) {
        for (i in 0 until size) action(get(i))
    }

    /** The first index of [point], or -1. */
    fun indexOf(point: Point): Int {
        for (i in 0 until size) if (items[i] == point.packed) return i
        return -1
    }

    operator fun contains(point: Point): Boolean = indexOf(point) >= 0

    val box: Box get() {
        if (size == 0) return Box.EMPTY
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = Int.MIN_VALUE
        var bottom = Int.MIN_VALUE
        for (i in 0 until size) {
            val point = Point(items[i])
            left = minOf(left, point.x)
            right = maxOf(right, point.x)
            top = minOf(top, point.y)
            bottom = maxOf(bottom, point.y)
        }
        return Box(left, top, right, bottom)
    }

    fun toList(): List<Point> = List(size) { get(it) }

    override fun equals(other: Any?): Boolean {
        if (other !is PointList || other.size != size) return false
        for (i in 0 until size) if (items[i] != other.items[i]) return false
        return true
    }

    override fun hashCode(): Int {
        var hash = 1L
        for (i in 0 until size) hash = hash * HASH_FACTOR + items[i]
        return hash.hashCode()
    }

    override fun toString(): String = toList().toString()

    private fun ensureRoom(count: Int) {
        val needed = size + count
        if (needed > items.size) items = items.copyOf(maxOf(needed, items.size * 2, DEFAULT_CAPACITY))
    }

    companion object {
        fun of(points: Collection<Point>): PointList {
            val list = PointList(points.size)
            for (point in points) list.add(point)
            return list
        }
    }
}

private const val DEFAULT_CAPACITY = 8
private const val Y_SIGN = 0x80000000L
private const val HASH_FACTOR = 31L
