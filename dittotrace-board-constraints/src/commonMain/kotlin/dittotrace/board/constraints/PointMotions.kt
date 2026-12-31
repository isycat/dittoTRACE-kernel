package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.drawing.Figure
import dittotrace.model.Uuid
import dittotrace.solver.Way
import dittotrace.solver.changing
import dittotrace.solver.motions

/** Where the constraints of a board let its items go. */
class Motions(
    /** The ways in which each place on the items can still go. One that stays where it is, is not among them. */
    val points: Map<Constraint.Member, List<Way>>,
    /** The circles and arcs whose radius can still change. */
    val rounds: Set<Uuid>,
    /** In how many ways the items can still go, all taken together. */
    val freedom: Int,
)

/** Where the items [ids] of this board can still go, by themselves or with others. */
fun Board.motions(ids: Set<Uuid>): Motions {
    val points = HashMap<Constraint.Member, List<Way>>()
    val rounds = HashSet<Uuid>()
    var freedom = 0
    val graph = ConstraintGraph(this)
    for (id in ids) {
        val item = if (id in graph) null else handles[id]?.let(items::get)
        if (item == null || item.isLocked) continue
        freedom += ConstraintModel(Cluster(listOf(HeldItem(item, handles.getValue(id))), emptyList())).freedom
        for (place in item.anchorPoints()) points[place.of(item)] = ANYWHERE
        if (item.isRound) rounds += id
    }
    for (cluster in graph.clusters(ids)) {
        val model = ConstraintModel(cluster)
        freedom += model.freedom
        val bodies = model.bodies.values.filter { it.held.id in ids }
        val places = bodies.map { it.held.item }.flatMap { item -> item.anchorPoints().map { it.of(item) } }
            .mapNotNull { member -> model.anchor(member)?.let { member to it } }
        places.zip(model.system.motions(places.map { it.second })) { (member, _), ways -> if (ways.isNotEmpty()) points[member] = ways }
        val radii = bodies.mapNotNull { body -> body.radius?.let { it to body.held.id } }
        val changing = model.system.changing(radii.map { it.first })
        for ((radius, id) in radii) if (radius in changing) rounds += id
    }
    return Motions(points, rounds, freedom)
}

private val ConstraintModel.freedom: Int get() = if (isEmpty) 0 else maxOf(0, system.diagnose().freedom)

private val BoardItem.isRound: Boolean get() = (this as? BoardShape)?.figure.let { it is Figure.Circle || it is Figure.Arc }

private val ANYWHERE = listOf(Way(1.0, 0.0), Way(0.0, 1.0))
