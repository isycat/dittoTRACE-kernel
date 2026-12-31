package dittotrace.board.lengths

import dittotrace.board.rules.BoardFacts
import dittotrace.nets.EqualLengths

/** A net that is to be as long as others. What is [there] of it comes to so many nanometres or attoseconds. */
data class EqualNet(val net: Int, val name: String, val there: Double, val isWhole: Boolean = true) {
    /** What it is compared by; null while something of it is still to be routed. */
    val amount: Double? get() = there.takeIf { isWhole }
}

/**
 * The [nets] that go by the class called [group] and are to be equally long, as [rule] says. What is not routed yet is not compared.
 */
class EqualNets(val group: String, val rule: EqualLengths, val within: Int, val nets: List<EqualNet>) {
    val longest: EqualNet? = nets.filter { it.amount != null }.maxByOrNull { it.amount ?: 0.0 }
    val shortest: EqualNet? = nets.filter { it.amount != null }.minByOrNull { it.amount ?: 0.0 }

    /** By how much the longest and the shortest differ. */
    val apart: Double get() = (longest?.amount ?: 0.0) - (shortest?.amount ?: 0.0)
    val areEqual: Boolean get() = apart <= within

    /** The least that a net may come to; null while there is none to measure against. */
    val least: Double? get() = longest?.amount?.minus(within)

    /** By how much [net] is too short, or 0. */
    fun shortageOf(net: EqualNet): Double {
        val least = least ?: return 0.0
        return maxOf(0.0, least - (net.amount ?: return 0.0))
    }

    /** What [net] may come to: no more than the longest of the others and not too much less. Null where there is none to measure against. */
    fun spanFor(net: Int): ClosedFloatingPointRange<Double>? {
        val most = nets.filter { it.net != net }.mapNotNull { it.amount }.maxOrNull() ?: return null
        return maxOf(0.0, most - within)..most
    }
}

/** The nets of each class that asks for equal lengths, in the order of their names. */
fun NetList.equalNets(facts: BoardFacts): List<EqualNets> {
    val groups = nets.groupBy { facts.netClass(it.net).classes.first() }.filterKeys { !it.isDefault }
    return groups.mapNotNull { (group, members) ->
        val rule = group.equalLengths
        val within = rule.within ?: return@mapNotNull null
        EqualNets(group.name, rule, within, members.filter { it.connections > 0 }.map { equalNet(it, rule) })
    }
}

/** What [state] comes to where nets are compared as [rule] says; null while something of it is still to be routed. */
fun NetList.amountOf(state: NetState, rule: EqualLengths): Double? = equalNet(state, rule).amount

private fun NetList.equalNet(state: NetState, rule: EqualLengths): EqualNet {
    val chain = if (rule.followsChains) chainOf(state) else null
    val there = when {
        chain != null -> if (rule.isInTime) chain.delay else chain.length
        rule.isInTime -> state.length.delay
        else -> state.length.total
    }
    return EqualNet(state.net, state.name, there, state.isWhole && chain?.isWhole != false)
}
