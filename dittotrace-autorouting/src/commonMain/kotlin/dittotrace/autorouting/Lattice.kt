package dittotrace.autorouting

import dittotrace.geometry.Box
import dittotrace.geometry.Point
import kotlin.math.ceil
import kotlin.math.floor

/** The places that tracks can turn at: [width] by [height] points, [pitch] apart, alike on all [layers]. */
internal class Lattice(val origin: Point, val pitch: Int, val width: Int, val height: Int, val layers: Int) {
    /** How many places a layer has. */
    val size: Int get() = width * height

    val box: Box get() = Box(origin.x, origin.y, origin.x + (width - 1) * pitch, origin.y + (height - 1) * pitch)

    fun index(x: Int, y: Int): Int = y * width + x

    fun at(x: Int, y: Int): Point = Point(origin.x + x * pitch, origin.y + y * pitch)

    fun at(index: Int): Point = at(index % width, index / width)

    /** The first column that is not left of [x]. */
    fun columnFrom(x: Double): Int = ceil((x - origin.x) / pitch).toInt().coerceAtLeast(0)

    /** The last column that is not right of [x]. */
    fun columnTo(x: Double): Int = floor((x - origin.x) / pitch).toInt().coerceAtMost(width - 1)

    fun rowFrom(y: Double): Int = ceil((y - origin.y) / pitch).toInt().coerceAtLeast(0)

    fun rowTo(y: Double): Int = floor((y - origin.y) / pitch).toInt().coerceAtMost(height - 1)

    /** The columns and rows in [box], cut to the lattice. */
    fun window(box: Box): Window =
        Window(columnFrom(box.left.toDouble()), rowFrom(box.top.toDouble()), columnTo(box.right.toDouble()), rowTo(box.bottom.toDouble()))

    val whole: Window get() = Window(0, 0, width - 1, height - 1)

    companion object {
        /** The lattice over [box] that has [through] on it. */
        fun over(box: Box, pitch: Int, through: Point, layers: Int): Lattice {
            val left = through.x - (through.x - box.left).floorDiv(pitch) * pitch
            val top = through.y - (through.y - box.top).floorDiv(pitch) * pitch
            return Lattice(Point(left, top), pitch, (box.right - left) / pitch + 1, (box.bottom - top) / pitch + 1, layers)
        }
    }
}

/** A part of a [Lattice], its last column and row included. */
internal class Window(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left + 1
    val height: Int get() = bottom - top + 1
    val isEmpty: Boolean get() = right < left || bottom < top

    fun merged(other: Window): Window = when {
        isEmpty -> other
        other.isEmpty -> this
        else -> Window(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))
    }

    /** This with [by] more on each side, cut to [whole]. */
    fun inflated(by: Int, whole: Window): Window = Window(
        maxOf(left - by, whole.left),
        maxOf(top - by, whole.top),
        minOf(right + by, whole.right),
        minOf(bottom + by, whole.bottom),
    )

    fun meets(other: Window, gap: Int): Boolean =
        left <= other.right + gap && other.left <= right + gap && top <= other.bottom + gap && other.top <= bottom + gap

    fun contains(x: Int, y: Int): Boolean = x in left..right && y in top..bottom
}

/** Rows of places next to each other: where something is on a [Lattice]. */
internal class Runs(capacity: Int = 16) {
    private var items = IntArray(capacity * FIELDS)
    var size: Int = 0
        private set

    val isEmpty: Boolean get() = size == 0

    fun add(y: Int, from: Int, to: Int) {
        if (to < from) return
        val at = size * FIELDS
        if (at == items.size) items = items.copyOf(maxOf(FIELDS, at * 2))
        items[at] = y
        items[at + 1] = from
        items[at + 2] = to
        size++
    }

    fun clear() {
        size = 0
    }

    /** Calls [action] with the row, the first and the last column of each. */
    inline fun forEach(action: (y: Int, from: Int, to: Int) -> Unit) {
        for (i in 0 until size) action(row(i), first(i), last(i))
    }

    fun row(i: Int): Int = items[i * FIELDS]
    fun first(i: Int): Int = items[i * FIELDS + 1]
    fun last(i: Int): Int = items[i * FIELDS + 2]

    /** How many places there are, those in two rows twice. */
    val count: Int get() {
        var sum = 0
        forEach { _, from, to -> sum += to - from + 1 }
        return sum
    }

    /** How many of them the place in column [x] of row [y] is in. */
    fun countAt(x: Int, y: Int): Int {
        var sum = 0
        forEach { row, from, to -> if (row == y && x in from..to) sum++ }
        return sum
    }

    val window: Window get() {
        var all = Window(0, 0, -1, -1)
        forEach { y, from, to -> all = all.merged(Window(from, y, to, y)) }
        return all
    }

    private companion object {
        const val FIELDS = 3
    }
}
