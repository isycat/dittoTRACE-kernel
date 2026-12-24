package dittotrace.snapping

import dittotrace.geometry.Point
import dittotrace.snapping.SnapCandidate.Nature
import dittotrace.snapping.SnapCandidate.Tier
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Says where the point can be with all of the candidates met. */
fun interface SnapTrial {
    operator fun invoke(from: Point, candidates: List<SnapCandidate>): SnapResult
}

/**
 * Chooses what a moved point snaps to. What it had snapped to before, [retained] and [sticky], counts as nearer by [hold], so
 * that the point does not jump between things about as far away.
 */
class SnapResolver(
    private val retained: SnapId? = null,
    private val sticky: Set<SnapId> = emptySet(),
    private val hold: Double = DEFAULT_HOLD,
    private val time: Duration = DEFAULT_TIME,
    private val clock: TimeSource = TimeSource.Monotonic,
    private val trial: SnapTrial = FREELY,
) {
    /**
     * Takes the candidates from the best to the worst and keeps each that can be met together with those kept before it,
     * until the point has nowhere left to move.
     */
    fun resolve(from: Point, candidates: List<SnapCandidate>): SnapResult {
        val base = trial(from, emptyList())
        return if (base.status == SnapResult.Status.OK) Choice(from, base, candidates.sortedWith(order())).made() else base
    }

    private fun isHeld(id: SnapId) = id == retained || id in sticky

    private fun order(): Comparator<SnapCandidate> = compareBy(
        { it.tier },
        { it.nature.rank },
        { -it.place.taken },
        { it.affinity },
        { maxOf(0.0, it.offset - if (isHeld(it.id)) hold else 0.0) },
        { !isHeld(it.id) },
        { it.id },
    )

    private inner class Choice(private val from: Point, private var result: SnapResult, private val ranked: List<SnapCandidate>) {
        private val kept = ArrayList<SnapCandidate>()
        private val isTried = BooleanArray(ranked.size)

        fun made(): SnapResult {
            val start = clock.markNow()
            ranked.indices.filter { ranked[it].tier == Tier.AUTHORED }.forEach(::take)
            ranked.indices.filter { ranked[it].tier == Tier.ANGLE }.let { angles ->
                angles.firstOrNull(::take)
                angles.forEach { isTried[it] = true }
            }
            firstLeft { it.nature == Nature.ANCHOR }?.let(::take)
            firstLeft { it.id == retained }?.let(::take)
            val isLate = takeRest { start.elapsedNow() >= time }
            return result.copy(
                status = if (isLate) SnapResult.Status.OUT_OF_TIME else result.status,
                accepted = kept.map { it.id },
                guides = kept.flatMap { it.guides },
            )
        }

        private inline fun firstLeft(isWanted: (SnapCandidate) -> Boolean) = ranked.indices.firstOrNull {
            !isTried[it] &&
                isWanted(ranked[it])
        }

        /** Whether anything was left out for want of time. The grid is still tried once on each axis. */
        private inline fun takeRest(isLate: () -> Boolean): Boolean {
            var isLeftOut = false
            val lateAxes = HashSet<Any>()
            for (i in ranked.indices) {
                if (isTried[i]) continue
                if (result.freedom == 0) break
                val candidate = ranked[i]
                if (isLate() && !(candidate.tier == Tier.GRID && lateAxes.add(candidate.place::class))) {
                    isLeftOut = true
                } else if (candidate.nature != Nature.LAYOUT ||
                    kept.none { it.nature == Nature.LAYOUT && it.place::class == candidate.place::class }
                ) {
                    take(i)
                }
            }
            return isLeftOut
        }

        private fun take(index: Int): Boolean {
            isTried[index] = true
            if (result.freedom == 0) return false
            kept.add(ranked[index])
            val tried = trial(from, kept)
            if (tried.status == SnapResult.Status.OK) result = tried else kept.removeLast()
            return tried.status == SnapResult.Status.OK
        }
    }

    companion object {
        /** How near things are snapped to on the screen, in pixels. */
        const val SCREEN_RADIUS: Double = 25.0

        const val DEFAULT_HOLD: Double = 5.0 / SCREEN_RADIUS

        val DEFAULT_TIME: Duration = 8.milliseconds

        /** Meets the candidates with a point that nothing else binds. */
        val FREELY: SnapTrial = SnapTrial { from, candidates ->
            meetingPlace(from, candidates.map { it.place }) ?: SnapResult(SnapResult.Status.IMPOSSIBLE, from)
        }
    }
}
