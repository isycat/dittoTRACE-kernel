package dittotrace.routing

import kotlin.jvm.JvmInline

/** Copper layers that follow each other, counted from 0 at the front. */
@JvmInline
value class LayerRange private constructor(private val packed: Int) {
    val start: Int get() = packed shr HALF
    val end: Int get() = packed.toShort().toInt()
    val isSingle: Boolean get() = start == end
    val isNone: Boolean get() = packed < 0

    operator fun contains(layer: Int): Boolean = !isNone && layer in start..end

    fun overlaps(other: LayerRange): Boolean = !isNone && !other.isNone && end >= other.start && start <= other.end

    fun merged(other: LayerRange): LayerRange = when {
        isNone -> other
        other.isNone -> this
        else -> of(minOf(start, other.start), maxOf(end, other.end))
    }

    /** The layers of both, or [NONE]. */
    fun intersection(other: LayerRange): LayerRange = if (overlaps(other)) of(maxOf(start, other.start), minOf(end, other.end)) else NONE

    override fun toString(): String = if (isNone) "no layers" else "layers $start to $end"

    companion object {
        private const val HALF = 16
        private const val LOW = 0xFFFF

        val NONE: LayerRange = LayerRange(-1)
        val ALL: LayerRange = of(0, 256)

        fun of(layer: Int): LayerRange = of(layer, layer)

        fun of(a: Int, b: Int): LayerRange = LayerRange((minOf(a, b) shl HALF) or (maxOf(a, b) and LOW))
    }
}
