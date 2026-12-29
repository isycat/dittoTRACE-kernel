package dittotrace.autorouting

import dittotrace.board.connectivity.Gap
import dittotrace.board.connectivity.Joint
import dittotrace.work.StopSign
import kotlin.random.Random

/** Finds out why nets are open still, and notes in the scope what can never be joined. */
internal class Reasons(private val scope: Scope, private val stop: StopSign) {
    fun of(state: Standing): List<OpenJoint> {
        val all = state.allGaps
        if (all.isEmpty()) return emptyList()
        val options = scope.options
        val area = options.area
        val free = if (stop.isUp()) emptySet() else routableAlone(state)
        val proof = Proof(scope, state, stop)
        val joints = all.map { gap ->
            val shut = whyShut(state, gap)
            val reason = when {
                area != null && (gap.from.at !in area || gap.to.at !in area) -> OpenJoint.Reason.OUT_OF_AREA
                shut != null -> shut
                stop.isUp() -> OpenJoint.Reason.STOPPED
                proof.isImpossible(gap) -> OpenJoint.Reason.IMPOSSIBLE
                gap.from.node.net !in free -> OpenJoint.Reason.NO_WAY
                options.mostVias != null && state.vias >= options.mostVias -> OpenJoint.Reason.TOO_MANY_VIAS
                else -> OpenJoint.Reason.NO_ROOM
            }
            OpenJoint(gap.from.node.net, gap.from.end, gap.to.end, reason)
        }
        scope.shut += proof.shut
        return joints
    }

    /** Why one of the ends of [gap] can never be joined to anything, as far as that is known already. */
    private fun whyShut(state: Standing, gap: Gap): OpenJoint.Reason? {
        if (scope.shut.isEmpty()) return null
        val clusters = state.book.facts.connectivity.value.wiring(gap.from.node.net).clusters
        return clusters.filter { gap.from.node in it.nodes || gap.to.node in it.nodes }.firstNotNullOfOrNull(scope::whyShut)
    }

    private val Joint.end: OpenJoint.End get() = OpenJoint.End(at, node.key)

    /** The open nets that can be routed where nothing else is laid. */
    private fun routableAlone(state: Standing): Set<Int> {
        val gaps = state.gaps
        if (gaps.isEmpty()) return emptySet()
        val nets = gaps.mapTo(HashSet()) { it.from.node.net }
        val bare = state.book.facts.board.edited {
            state.book.facts.view.forEach { if (it.net !in nets && scope.isOurs(it)) remove(it.key.handle) }
        }
        val before = countsOf(gaps)
        val book = Pass(state.book.after(bare), scope.task(nets.sorted()), stop, Random(0)).run()
        val after = book.facts.connectivity.value.let { all -> countsOf(nets.flatMap { scope.gapsOf(all.wiring(it)) }) }
        return nets.filterTo(HashSet()) { (after[it] ?: 0) < before.getValue(it) }
    }

    private fun countsOf(gaps: List<Gap>): Map<Int, Int> = gaps.groupingBy { it.from.node.net }.eachCount()
}
