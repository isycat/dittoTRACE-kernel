package dittotrace.board.channels

import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.box
import dittotrace.model.Uuid

/** Footprints elsewhere that are wired like those of a selection. */
class ChannelCandidate internal constructor(
    /** The handles of the footprints by those of the selection that they stand for. */
    val pairs: Map<Int, Int>,
    /** The footprints of the selection that none was found for. */
    val missing: Set<Int>,
    /** Whether there were so many ways to pair the footprints up that the search was given up. */
    val isUndecided: Boolean = false,
)

/**
 * What a selection is repeated for. Footprints that one of the channels lacks are not in [reference]. The others are placed from the
 * footprint [anchor].
 */
class ChannelPlan(
    val reference: Channel,
    val targets: Map<Channel, ChannelMatch.Same>,
    val anchor: Uuid,
    /** Why some of the candidates are not among the targets. */
    val refused: Map<ChannelCandidate, List<String>>,
)

/** Some items of a board that are looked for elsewhere on it. */
class ChannelSelection internal constructor(private val on: ChannelBoard, handles: Collection<Int>) {
    private val items: Set<Int> = handles.flatMapTo(LinkedHashSet()) { if (on.board.items[it] is Group) on.contents(it) else listOf(it) }

    /** The handles of the footprints. */
    val parts: Set<Int> = items.filterTo(LinkedHashSet()) { on.board.items[it] is Footprint }

    /**
     * Where the same circuit is again: on other sheets like the one that the footprints are from, or else wherever footprints are wired
     * alike. With [allowsMissing] a candidate can lack footprints that only one net joins to the others.
     */
    fun candidates(allowsMissing: Boolean = false): List<ChannelCandidate> =
        if (parts.isEmpty()) emptyList() else TwinSearch(on, parts, allowsMissing).candidates()

    /** How the selection is repeated for those of [candidates] that fit; null where they have none of the footprints in common. */
    fun plan(candidates: List<ChannelCandidate>, anchor: Uuid? = null): ChannelPlan? {
        val refused = LinkedHashMap<ChannelCandidate, List<String>>()
        val decided = candidates.filterNot { it.isUndecided }
        (candidates - decided).forEach { refused[it] = listOf("There are too many ways to pair up the footprints.") }
        val first = plan(decided, anchor, refused) ?: return null
        val fitting = decided.filterNot(refused::containsKey)
        // Without those that do not fit, the reference may have more footprints.
        return if (fitting.size == decided.size) first else plan(fitting, anchor, refused)
    }

    private fun plan(
        candidates: List<ChannelCandidate>,
        wanted: Uuid?,
        refused: MutableMap<ChannelCandidate, List<String>>,
    ): ChannelPlan? {
        val missing = candidates.flatMapTo(HashSet()) { it.missing }
        val chosen = items - missing
        val reference = Channel(on, parts - missing, on.outlineOf(items), chosen = chosen)
        if (reference.parts.isEmpty()) return null
        val anchor = reference.parts.find { on.footprint(it).id == wanted } ?: reference.parts.maxBy { on.box(it)?.area ?: 0L }
        val channels = candidates.associateWith { found ->
            val others = reference.parts.mapTo(LinkedHashSet()) { found.pairs.getValue(it) }
            Channel(on, others, on.outlineOf(others))
        }
        val shared = netsInside(channels.values + reference)
        val id = on.footprint(anchor).id
        val targets = LinkedHashMap<Channel, ChannelMatch.Same>()
        for ((candidate, channel) in channels) {
            when (val match = match(reference, channel, shared)) {
                is ChannelMatch.Different -> refused[candidate] = match.reasons
                is ChannelMatch.Same -> {
                    val outline = Way.between(reference, channel, match.pairs, id).of(reference.outline)
                    targets[Channel(on, channel.parts, outline)] = match
                }
            }
        }
        return ChannelPlan(reference, targets, id, refused)
    }

    /**
     * The footprints of the selection and those next to them that are wired the same elsewhere too. With [toLargest] it goes on from
     * those as far as that holds.
     */
    fun expanded(toLargest: Boolean): Set<Int> {
        var triesLeft = MOST_TRIES
        fun isRepeated(parts: Set<Int>): Boolean {
            triesLeft--
            return TwinSearch(on, parts, allowsMissing = false).candidates().any { !it.isUndecided }
        }
        if (parts.isEmpty() || !isRepeated(parts)) return parts
        if (toLargest) wholeSheet()?.takeIf(::isRepeated)?.let { return it }
        val found = LinkedHashSet(parts)
        var isGrowing = true
        while (isGrowing) {
            isGrowing = false
            val rejected = HashSet<Int>()
            val nets = on.nets(found).filter { on.owners.getValue(it).size <= MOST_OWNERS }.sorted()
            for (next in nets.flatMapTo(LinkedHashSet()) { on.owners.getValue(it) }) {
                if (triesLeft <= 0) return found
                if (next in found || next in rejected) continue
                if (isRepeated(found + next)) {
                    found += next
                    isGrowing = toLargest
                } else {
                    rejected += next
                }
            }
        }
        return found
    }

    /** All that is on the sheet of the footprints, where they are on one and not all of it. */
    private fun wholeSheet(): Set<Int>? {
        val sheet = on.footprint(parts.first()).origin.path.steps.dropLast(1)
        if (sheet.isEmpty()) return null
        val all = on.footprints.filterTo(LinkedHashSet()) { on.footprint(it).origin.path.steps.dropLast(1) == sheet }
        return all.takeIf { it.size > parts.size && it.containsAll(parts) }
    }

    private companion object {
        const val MOST_TRIES = 400

        /** Nets with more footprints are supplies, which say nothing about what belongs together. */
        const val MOST_OWNERS = 12
    }
}
