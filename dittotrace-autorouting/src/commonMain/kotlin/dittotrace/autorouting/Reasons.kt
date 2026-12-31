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
        val before = countsOf(state.gaps)
        val alone = if (stop.isUp()) before else openAlone(state)
        val proof = Proof(scope, state, stop)
        val joints = all.map { gap ->
            val shut = whyShut(state, gap)
            val reason = when {
                area != null && (gap.from.at !in area || gap.to.at !in area) -> OpenJoint.Reason.OUT_OF_AREA
                shut != null -> shut
                scope.sides?.isAcross(
                    state.book.facts.connectivity.value.wiring(gap.from.node.net),
                    gap,
                ) == true -> OpenJoint.Reason.TOO_MANY_VIAS
                stop.isUp() -> OpenJoint.Reason.STOPPED
                // What goes when nothing else is there needs no proof, which can take many seconds.
                (alone[gap.from.node.net] ?: 0) > 0 && proof.isImpossible(gap) -> OpenJoint.Reason.IMPOSSIBLE
                (alone[gap.from.node.net] ?: 0) >= before.getValue(gap.from.node.net) -> OpenJoint.Reason.NO_WAY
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

    /** For the nets that are open in [state] how much of them still is where nothing else is laid. */
    private fun openAlone(state: Standing): Map<Int, Int> {
        if (state.gaps.isEmpty()) return emptyMap()
        val nets = state.gaps.mapTo(HashSet()) { it.from.node.net }
        val bare = state.book.facts.board.edited {
            state.book.facts.view.forEach { if (it.net !in nets && scope.isOurs(it)) remove(it.key.handle) }
        }
        val book = Pass(state.book.after(bare), scope.task(nets.sorted()), stop, Random(0)).run()
        return book.facts.connectivity.value.let { all -> countsOf(nets.flatMap { scope.gapsOf(all.wiring(it)) }) }
    }

    private fun countsOf(gaps: List<Gap>): Map<Int, Int> = gaps.groupingBy { it.from.node.net }.eachCount()
}
