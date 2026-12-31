package dittotrace.board.checks

import dittotrace.board.rules.Constraint
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.partner
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem

/**
 * What of [net] a rule asks the length of, or the delay where [isTime]: the [amount] that [items] come to, and what it may be. Where a
 * rule limits by how much nets differ, that is taken as a limit for all but the longest of them.
 */
class LimitedRoute(
    val net: Int,
    val items: List<PlacedItem>,
    val amount: Double,
    val least: Double,
    val most: Double,
    val isTime: Boolean,
) {
    val isTooShort: Boolean get() = amount < least
    val isTooLong: Boolean get() = amount > most
}

/** All routes whose lengths the rules of this state of a board limit. */
fun BoardReport.limitedRoutes(): List<LimitedRoute> = scope.limited(scope.routes)

/**
 * All routes whose lengths rules limit, without a check of anything else. It is quicker with [among], which has to have all nets whose
 * lengths are limited: see [netsWithLengths].
 */
fun RuleBook.limitedRoutes(among: Set<Int>? = null): List<LimitedRoute> =
    CheckScope(this, BoardSurroundings()).let { scope -> scope.limited(Routes.of(scope, older = null, among)) }

/** The nets that rules limit the lengths of, whether they are laid yet or not. */
fun RuleBook.netsWithLengths(): Set<Int> {
    val kinds = listOf(ConstraintKind.LENGTH, ConstraintKind.SKEW).filter(::has)
    if (kinds.isEmpty()) return emptySet()
    val judge = Judge(this, isPlanned = true)
    val nets = HashSet<Int>()
    facts.view.forEach { item ->
        val isLimited = item is PadItem && item.net > 0 && kinds.any { judge.verdict(it, item, null, item.mainLayer).rule != null }
        if (isLimited) nets += item.net
    }
    return nets
}

private fun CheckScope.limited(routes: Routes): List<LimitedRoute> = routes.byRule.flatMap { (rule, routes) ->
    rule.constraints.flatMap { limited(it, routes) }
}

private fun CheckScope.limited(constraint: Constraint, routes: List<NetRoute>): List<LimitedRoute> {
    val limits = constraint.limits
    val most = limits.most?.toDouble()
    fun NetRoute.amount() = if (constraint.isTime) length.delay else length.total
    fun NetRoute.limited(least: Double, most: Double) = LimitedRoute(net, items, amount(), least, most, constraint.isTime)
    return when {
        constraint.kind == ConstraintKind.LENGTH -> routes.map { it.limited(limits.least?.toDouble() ?: 0.0, most ?: Double.MAX_VALUE) }
        constraint.kind != ConstraintKind.SKEW || most == null -> emptyList()
        else -> {
            val groups = if (constraint.isWithinPairs) pairs(routes) else listOf(routes)
            groups.flatMap { group ->
                val amounts = group.associateWith { this.routes.amountOf(it, constraint) }
                val longest = amounts.values.maxOrNull() ?: 0.0
                // What of its chain is on other nets is not for the net itself to have.
                group.map { route -> (amounts.getValue(route) - route.amount()).let { route.limited(longest - most - it, longest - it) } }
            }
        }
    }
}

/** Those of [routes] that are pairs of nets. */
private fun CheckScope.pairs(routes: List<NetRoute>): List<List<NetRoute>> {
    val byNet = routes.associateBy { it.net }
    return routes.mapNotNull { route ->
        val partner = facts.partner(route.net)?.takeIf { it > route.net }?.let(byNet::get)
        partner?.let { listOf(route, it) }
    }
}
