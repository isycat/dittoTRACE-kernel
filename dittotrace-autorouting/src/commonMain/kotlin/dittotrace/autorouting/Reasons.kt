package dittotrace.autorouting

import dittotrace.board.connectivity.Gap
import dittotrace.board.connectivity.Joint
import dittotrace.work.StopSign
import kotlin.random.Random

/** Finds out why nets are open still. */
internal class Reasons(private val scope: Scope, private val options: AutoRouteOptions, private val stop: StopSign) {
    fun of(state: Standing): List<OpenJoint> {
        if (state.gaps.isEmpty()) return emptyList()
        val area = options.area
        val free = if (stop.isUp()) emptySet() else routableAlone(state)
        val proof = Proof(scope, state, stop)
        return state.gaps.map { gap ->
            val reason = when {
                area != null && (gap.from.at !in area || gap.to.at !in area) -> OpenJoint.Reason.OUT_OF_AREA
                stop.isUp() -> OpenJoint.Reason.STOPPED
                proof.isImpossible(gap) -> OpenJoint.Reason.IMPOSSIBLE
                gap.from.node.net !in free -> OpenJoint.Reason.NO_WAY
                options.mostVias != null && state.vias >= options.mostVias -> OpenJoint.Reason.TOO_MANY_VIAS
                else -> OpenJoint.Reason.NO_ROOM
            }
            OpenJoint(gap.from.node.net, gap.from.end, gap.to.end, reason)
        }
    }

    private val Joint.end: OpenJoint.End get() = OpenJoint.End(at, node.key)

    /** The open nets that can be routed where nothing else is laid. */
    private fun routableAlone(state: Standing): Set<Int> {
        val nets = state.gaps.mapTo(HashSet()) { it.from.node.net }
        val bare = state.book.facts.board.edited {
            state.book.facts.view.forEach { if (it.net !in nets && scope.isOurs(it)) remove(it.key.handle) }
        }
        val before = countsOf(state.gaps)
        val book = Pass(state.book.after(bare), scope.task(nets.sorted()), stop, Random(0)).run()
        val after = book.facts.connectivity.value.let { all -> countsOf(nets.flatMap { all.wiring(it).gaps }) }
        return nets.filterTo(HashSet()) { (after[it] ?: 0) < before.getValue(it) }
    }

    private fun countsOf(gaps: List<Gap>): Map<Int, Int> = gaps.groupingBy { it.from.node.net }.eachCount()
}
