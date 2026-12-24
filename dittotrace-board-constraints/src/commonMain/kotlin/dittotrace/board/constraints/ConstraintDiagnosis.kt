package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Constraint
import dittotrace.model.Uuid

/** How much the constraints on an item leave open. */
enum class Hold { LOOSE, FIRM, CONTRADICTORY }

/** What is right and wrong with the constraints of a board. */
data class ConstraintDiagnosis(
    /** In how many ways the constrained items can still move. */
    val freedom: Int = 0,
    /** The items that constraints are about. */
    val holds: Map<Uuid, Hold> = emptyMap(),
    /** Constraints that cannot all hold. */
    val conflicting: List<Uuid> = emptyList(),
    /** Constraints that follow from others. */
    val redundant: List<Uuid> = emptyList(),
    /** Constraints that name an item that is not there, or that do not fit theirs. */
    val faulty: List<Uuid> = emptyList(),
)

/** Finds what is wrong with constraints, and only looks at those again that changed since the last time. */
class ConstraintDiagnoser {
    private var known: Map<Set<Uuid>, Known> = emptyMap()

    /** How many groups of constraints were solved up to now. */
    var solutions: Int = 0
        private set

    /** What was found for a group: [found], as long as it has these [items] and [constraints]. */
    private class Known(val items: Map<Uuid, Pair<BoardItem, Boolean>>, val constraints: Set<Constraint>, val found: ConstraintDiagnosis)

    fun diagnose(board: Board): ConstraintDiagnosis {
        val graph = ConstraintGraph(board)
        val old = known
        val now = HashMap<Set<Uuid>, Known>()
        for (cluster in graph.clusters(graph.ids)) {
            val key = cluster.constraints.mapTo(HashSet()) { it.id }
            val items = cluster.items.associate { it.id to (it.item to it.isLocked) }
            val constraints = cluster.constraints.toHashSet()
            now[key] =
                old[key]?.takeIf { it.items == items && it.constraints == constraints } ?: Known(items, constraints, diagnose(cluster))
        }
        known = now
        val found = now.values.map { it.found }
        val unnamed = graph.constraints.values.filter { constraint ->
            constraint.members.isEmpty() || constraint.members.any { graph.item(it.id) == null }
        }
        return ConstraintDiagnosis(
            found.sumOf { it.freedom },
            found.flatMap { it.holds.entries }.associate { it.toPair() },
            found.flatMap { it.conflicting },
            found.flatMap { it.redundant },
            (found.flatMap { it.faulty } + unnamed.map { it.id }).distinct().sorted(),
        )
    }

    private fun diagnose(cluster: Cluster): ConstraintDiagnosis {
        val model = ConstraintModel(cluster)
        if (model.isEmpty) return ConstraintDiagnosis(faulty = model.unmet)
        solutions++
        model.settle(isSteady = true)
        val state = model.state()
        val hold = when {
            state.conflicting.isNotEmpty() -> Hold.CONTRADICTORY
            state.freedom > 0 -> Hold.LOOSE
            else -> Hold.FIRM
        }
        val freedom = maxOf(0, state.freedom)
        return ConstraintDiagnosis(freedom, cluster.items.associate { it.id to hold }, state.conflicting, state.redundant, model.unmet)
    }
}
