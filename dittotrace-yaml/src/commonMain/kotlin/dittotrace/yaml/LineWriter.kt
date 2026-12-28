package dittotrace.yaml

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.syntax.ByteSink
import dittotrace.syntax.exact
import dittotrace.syntax.fixed
import kotlin.math.roundToLong

/**
 * Writes one line of words with a space between them. Lengths have [places] places after the point. Text that can be anything never
 * stands in a line: it has a key of its own.
 */
class LineWriter internal constructor(private val sink: ByteSink, private val places: Int) {
    private var start = 0

    internal fun begin() {
        start = sink.size
    }

    val isEmpty: Boolean get() = sink.size == start

    private fun space() {
        if (!isEmpty) sink.byte(' '.code)
    }

    /** Appends [word], which is one of the format's own: letters, digits and dashes. */
    fun word(word: String): LineWriter {
        space()
        sink.ascii(word)
        return this
    }

    fun length(value: Int): LineWriter {
        space()
        sink.fixed(value.toLong(), places)
        return this
    }

    fun whole(value: Long): LineWriter {
        space()
        sink.fixed(value, 0)
        return this
    }

    fun number(value: Double): LineWriter {
        space()
        sink.exact(value)
        return this
    }

    /** Appends [value] in degrees, without what sums of angles leave in the last digits. */
    fun angle(value: Angle): LineWriter = number(value.cleaned().degrees)

    fun id(id: Uuid): LineWriter = word(id.toString())

    /** Appends [at] as `x,y`, right after [mark]. */
    fun point(at: Point, mark: String = ""): LineWriter {
        space()
        sink.ascii(mark)
        sink.fixed(at.x.toLong(), places)
        sink.byte(','.code)
        sink.fixed(at.y.toLong(), places)
        return this
    }
}

/** This angle to a thousand-millionth of a degree. */
fun Angle.cleaned(): Angle = Angle((degrees * ANGLE_PARTS).roundToLong() / ANGLE_PARTS)

private const val ANGLE_PARTS = 1e9
