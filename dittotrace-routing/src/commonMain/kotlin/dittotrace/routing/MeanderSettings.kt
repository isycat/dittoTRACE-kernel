package dittotrace.routing

import kotlin.math.max
import kotlin.math.min

/** A length in nanometres or a delay in attoseconds that is wanted, and between what it may be. */
data class TuneTarget(val least: Long, val wanted: Long, val most: Long) {
    val isOpen: Boolean get() = wanted >= OPEN_END

    /** What is left of this when [part] of it is there already. */
    fun without(part: Long): TuneTarget = if (isOpen) {
        this
    } else {
        val rest = max(0, wanted - part)
        TuneTarget(max(0, least - part), rest, max(rest, most - part))
    }

    /** What keeps both to this and to [other], where that is possible. */
    fun within(other: TuneTarget): TuneTarget = when {
        isOpen -> other
        other.isOpen -> this
        else -> TuneTarget(max(least, other.least), min(wanted, other.wanted), min(most, other.most))
    }

    companion object {
        private const val OPEN_END = 1_000_000_000_000
        private const val TOLERANCE = 100_000

        /** Anything will do; as much as fits is made. */
        val OPEN = TuneTarget(0, OPEN_END, OPEN_END)

        fun of(wanted: Long): TuneTarget = if (wanted >= OPEN_END) OPEN else TuneTarget(wanted - TOLERANCE, wanted, wanted + TOLERANCE)

        /** What [limits] ask for. Without a wanted value it is the least. */
        fun of(limits: RoutingLimits): TuneTarget {
            val usual = of((limits.preferred ?: limits.least ?: 0).toLong())
            return usual.copy(least = limits.least?.toLong() ?: usual.least, most = limits.most?.toLong() ?: usual.most)
        }
    }
}

/** How the turns look that make a track longer, and how long it is to be. */
data class MeanderSettings(
    val leastAmplitude: Int = 200_000,
    val mostAmplitude: Int = 1_000_000,
    /** From one turn to the next. */
    val spacing: Int = 600_000,
    /** By how much amplitudes are tried smaller until a turn fits. */
    val step: Int = 50_000,
    val isRounded: Boolean = true,
    /** How round corners are, in percent of the largest radius that the spacing allows. */
    val cornerPercent: Int = 80,
    val isSingleSided: Boolean = false,
    val firstSide: Side = Side.LEFT,
    val length: TuneTarget = TuneTarget.OPEN,
    val delay: TuneTarget = TuneTarget.OPEN,
    /** What the whole net chain that the net is part of comes to. */
    val chainLength: TuneTarget = TuneTarget.OPEN,
    val chainDelay: TuneTarget = TuneTarget.OPEN,
    /** How much longer the track is to be than its partner in the pair. */
    val skew: TuneTarget = TuneTarget.of(0),
    val skewDelay: TuneTarget = TuneTarget.of(0),
    /** Whether the delays count and not the lengths. */
    val isInTime: Boolean = false,
    /** Whether the points where the tuned part starts and ends stay points of the track. */
    val keepsEnds: Boolean = false,
) {
    init {
        require(step > 0) { "Amplitudes have to get smaller from one try to the next" }
    }

    /** The side of the track that the first turn is on, seen in the direction of the track. */
    enum class Side {
        LEFT,

        /** The side the pointer is on. */
        POINTER,
        RIGHT,
        ;

        val opposite: Side get() = entries[RIGHT.ordinal - ordinal]
    }
}
