package dittotrace.drawing.format

import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.model.Uuid

/**
 * Works out the id of an item from what it is and where. The same always gives the same id, on every platform, so that a file need not
 * hold the ids that nothing names. How it does so can never change, as files may name what it gave.
 */
class IdMixer(kind: Kind) {
    /** What an item is. New kinds go to the end, as the place in this list has a part in the ids. */
    enum class Kind {
        TRACK,
        VIA,
        AREA,
        PART,
        PAD,
        PART_ITEM,
        DRAWING,
        GROUP,
        GENERATED,
        CONSTRAINT,
        WIRE,
        MARK,
        LABEL,
        SYMBOL_PIN,
        SHEET_PIN,
    }

    private var first = FIRST_START + kind.ordinal
    private var second = SECOND_START

    fun add(value: Long): IdMixer {
        first = mixed(first xor value)
        second = mixed(second + value * SPREAD).rotateLeft(TURN)
        return this
    }

    fun add(value: Int): IdMixer = add(value.toLong())

    fun add(at: Point): IdMixer = add(at.packed)

    fun add(id: Uuid): IdMixer = add(id.high).add(id.low)

    fun add(text: String): IdMixer = add(text.length).also { for (c in text) add(c.code) }

    fun add(line: Polyline): IdMixer = add(line.size).also { for (i in line.indices) add(line[i]) }

    /** Adds what [figure] is given by. */
    fun add(figure: Figure): IdMixer = when (figure) {
        is Figure.Segment -> add(SEGMENT).add(figure.start).add(figure.end)
        is Figure.Rectangle -> add(RECTANGLE).add(figure.start).add(figure.end).add(figure.cornerRadius)
        is Figure.Arc -> add(ARC).add(figure.start).add(figure.mid).add(figure.end)
        is Figure.Circle -> add(CIRCLE).add(figure.center).add(figure.edge)
        is Figure.Polygon -> add(POLYGON).add(figure.line)
        is Figure.Bezier -> add(BEZIER).add(figure.start).add(figure.startControl).add(figure.endControl).add(figure.end)
        is Figure.Ellipse -> add(ELLIPSE).add(figure.center).add(figure.majorRadius).add(figure.minorRadius)
    }

    /** The id, marked as one that a program worked out in its own way. */
    fun id(): Uuid = Uuid(
        mixed(first + second) and VERSION_MASK.inv() or VERSION,
        mixed(second xor first.rotateLeft(TURN)) and VARIANT_MASK.inv() or VARIANT,
    )

    private fun mixed(value: Long): Long {
        var mixed = value * SPREAD
        mixed = (mixed xor (mixed ushr FIRST_SHIFT)) * FIRST_FACTOR
        mixed = (mixed xor (mixed ushr SECOND_SHIFT)) * SECOND_FACTOR
        return mixed xor (mixed ushr LAST_SHIFT)
    }

    private companion object {
        const val SEGMENT = 1
        const val RECTANGLE = 2
        const val ARC = 3
        const val CIRCLE = 4
        const val POLYGON = 5
        const val BEZIER = 6
        const val ELLIPSE = 7
        const val FIRST_START = 0x1CE5_7ACEL
        const val SECOND_START = 0x0DD5_7ACEL
        const val SPREAD = -0x61c8864680b583ebL
        const val FIRST_FACTOR = -0x40a7b892e31b1a47L
        const val SECOND_FACTOR = -0x6b2fb644ecceee15L
        const val TURN = 23
        const val FIRST_SHIFT = 30
        const val SECOND_SHIFT = 27
        const val LAST_SHIFT = 31
        const val VERSION_MASK = 0xF000L
        const val VERSION = 0x8000L
        const val VARIANT_MASK = 3L shl 62
        const val VARIANT = 1L shl 63
    }
}

/** The ids of the items of one file, of which equal items get different ones by count. */
class GivenIds {
    private val given = HashSet<Uuid>()

    fun unique(id: Uuid): Uuid {
        var free = id
        while (!given.add(free)) free = free.next()
        return free
    }
}
