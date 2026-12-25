package dittotrace.board.channels

import dittotrace.board.Footprint
import dittotrace.board.Nets
import dittotrace.geometry.sharedEnd
import dittotrace.model.compareNatural

/** The nets with two pads or more in each of two [channels] that have no footprint in common, as supplies are. */
internal fun netsInside(channels: List<Channel>): Set<Int> {
    val users = HashMap<Int, MutableList<Channel>>()
    val shared = HashSet<Int>()
    for (channel in channels) {
        for (net in Circuit.netsInside(channel.parts.map(channel.on::footprint))) {
            if (net in shared) continue
            val others = users.getOrPut(net) { ArrayList() }
            if (others.any { other -> other.parts.none(channel.parts::contains) }) shared += net else others += channel
        }
    }
    return shared
}

/**
 * Pairs up the footprints of [reference] and [target] by how they are wired, or where that fails by their symbols. The nets in
 * [shared] say nothing about either.
 */
internal fun match(reference: Channel, target: Channel, shared: Set<Int>): ChannelMatch {
    val common = if (reference.on === target.on) reference.parts intersect target.parts else emptySet()
    if (common.isNotEmpty()) {
        val names = common.map { target.on.footprint(it).reference }.sortedWith(::compareNatural).joinToString()
        return ChannelMatch.Different(listOf("Both channels have the same footprints: $names."))
    }
    val own = reference.footprintsWithNetsOf(target)
    val other = target.parts.associateWith(target.on::footprint)
    val result = Circuit.beside(own, other.values, shared)
        .match(Circuit.beside(other, own.values, shared), target.on.board.nets::name)
    return when (result) {
        is CircuitMatch.Same -> ChannelMatch.Same(result.pairs)
        is CircuitMatch.Different -> pairsBySymbol(own, other)?.let(ChannelMatch::Same)
            ?: ChannelMatch.Different(result.reasons.map(Mismatch::whole))
    }
}

private val Mismatch.whole: String get() = if (reference.isNotEmpty() && candidate.isEmpty()) "$reference: $text" else text

/**
 * The footprints of this channel with their nets as [other] numbers them. A net that the board of that does not have, or that only
 * a pin gave its name, gets a number that is not in use there.
 */
private fun Channel.footprintsWithNetsOf(other: Channel): Map<Int, Footprint> {
    val footprints = parts.associateWith(on::footprint)
    if (on === other.on) return footprints
    fun number(net: Int): Int = when (net) {
        Nets.NONE -> Nets.NONE
        else -> on.board.nets.name(net).takeUnless(::isAutomaticNet)?.let(other.on.board.nets::find) ?: -net
    }
    return footprints.mapValues { (_, footprint) -> footprint.copy(pads = footprint.pads.map { it.copy(net = number(it.net)) }) }
}

/** Pairs footprints whose symbols are the same but for the sheet that they are in; null where one has none or several like it. */
private fun pairsBySymbol(own: Map<Int, Footprint>, others: Map<Int, Footprint>): Map<Int, Int>? {
    if (own.isEmpty() || own.size != others.size) return null
    val byEnd = others.entries.groupBy { it.value.origin.path.steps.lastOrNull() }
    val pairs = HashMap<Int, Int>()
    val used = HashSet<Int>()
    for ((handle, footprint) in own) {
        val path = footprint.origin.path
        val candidates = byEnd[path.steps.lastOrNull() ?: return null] ?: return null
        val longest = candidates.maxOf { path.sharedEnd(it.value.origin.path) }
        val (found, other) = candidates.singleOrNull { path.sharedEnd(it.value.origin.path) == longest } ?: return null
        if (footprint.source != other.source || footprint.pads.size != other.pads.size || !used.add(found)) return null
        pairs[handle] = found
    }
    return pairs
}
