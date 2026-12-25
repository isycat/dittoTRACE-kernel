package dittotrace.board.channels

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.joints
import dittotrace.geometry.IntList
import dittotrace.model.LibraryId
import dittotrace.model.UuidPath

/**
 * Finds which part of [target] does what each part of [reference] does. The part with the fewest candidates is paired first, and
 * a pair that leaves another part without any is given up at once. A pair narrows down only the candidates of parts on its nets.
 */
internal class CircuitMatcher(private val reference: Circuit, private val target: Circuit, private val netName: (Int) -> String) {
    private val parts = reference.parts
    private val others = target.parts
    private val open = reference.open + target.open
    private val likeness = HashMap<Pair<PartKind, PartKind>, Boolean>()
    private val faults = ArrayList<Mismatch>()

    /** For each part those of the other circuit that may stand for it, the best first, and whether they still can. */
    private val candidates = ArrayList<IntArray>()
    private val isAlive = ArrayList<BooleanArray>()
    private val alive = IntArray(parts.size)

    /** Which candidate is paired with each part, -1 for none. */
    private val paired = IntArray(parts.size) { -1 }
    private val nets = HashMap<Int, Int>()

    /** What was struck out, as a part and the place of its candidate. */
    private val struck = IntList()
    private val partsOnNet = HashMap<Int, MutableList<Int>>().also { map ->
        parts.forEachIndexed { i, part ->
            part.pins.map { it.net }.distinct().forEach { net -> if (net !in open) map.getOrPut(net) { ArrayList() } += i }
        }
    }
    private val partsWith: List<List<Pair<Int, Int>>> by lazy {
        val lists = List(others.size) { ArrayList<Pair<Int, Int>>() }
        candidates.forEachIndexed { i, list -> list.forEachIndexed { place, other -> lists[other] += i to place } }
        lists
    }
    private var tries = 0

    fun match(): CircuitMatch {
        val misfits = misfits()
        if (misfits.isNotEmpty()) return CircuitMatch.Different(misfits)
        for (part in parts) {
            val (fitting, why) = candidatesOf(part)
            if (fitting.isEmpty() && faults.isEmpty()) faults += why
            candidates += fitting
            isAlive += BooleanArray(fitting.size) { true }
            alive[candidates.lastIndex] = fitting.size
        }
        if (alive.none { it == 0 } && pair(0)) {
            return CircuitMatch.Same(parts.indices.associate { parts[it].handle to others[candidates[it][paired[it]]].handle })
        }
        if (tries >= MOST_TRIES) {
            val text = "Gave up after $MOST_TRIES attempts to pair up the two areas. Either their connections differ, or too many " +
                "components are interchangeable to tell apart."
            faults.add(0, Mismatch(text))
        }
        return CircuitMatch.Different(faults)
    }

    private fun misfits(): List<Mismatch> = when {
        parts.isEmpty() && others.isEmpty() -> listOf(Mismatch("Neither area has any footprints to match."))
        parts.isEmpty() -> listOf(Mismatch("The reference area has no footprints to match."))
        others.isEmpty() -> listOf(Mismatch("The target area has no footprints to match."))
        parts.size != others.size ->
            listOf(Mismatch("The reference area has ${parts.size} components and the target area has ${others.size}."))
        else -> PartCounts(parts).differences(PartCounts(others))
    }

    private fun PartKind.isLikeKnown(other: PartKind) = likeness.getOrPut(this to other) { isLike(other) }

    /** The parts that are like [part] and joined like it, or why none is. */
    private fun candidatesOf(part: Part): Pair<IntArray, Mismatch> {
        val fitting = ArrayList<Int>()
        var why = Mismatch("No compatible component found in the target area.", part.reference)
        var best = -1
        others.forEachIndexed { i, other ->
            val fault = faultOf(part, other)
            if (fault == null) {
                if (isConsistent(part, other)) fitting += i
                return@forEachIndexed
            }
            val rank = when {
                other.reference == part.reference -> SAME_NAME
                part.kind.isLikeKnown(other.kind) -> SAME_KIND
                part.kind.isNamedLike(other.kind) -> LIKE_NAME
                else -> 0
            }
            if (rank >= best) {
                best = rank
                why = fault
            }
        }
        fun shared(other: Part) = part.pins.indices.count { part.pins[it].net == other.pins[it].net }
        fitting.sortWith(compareByDescending<Int> { shared(others[it]) }.thenBy { others[it].reference }.thenBy { it })
        return fitting.toIntArray() to why
    }

    private fun faultOf(part: Part, other: Part): Mismatch? {
        val text = when {
            part.pins.size != other.pins.size ->
                "Component ${part.reference} has ${part.pins.size} pads but candidate ${other.reference} has ${other.pins.size}."
            part.kind.isLikeKnown(other.kind) -> part.pins.indices.firstNotNullOfOrNull { pinFault(part, other, it) }
            part.kind.isNamedLike(other.kind) ->
                "Library link mismatch: ${part.reference} expects '${part.sourceName}' but candidate ${other.reference} is " +
                    "'${other.sourceName}'."
            else ->
                "Reference prefix mismatch: ${part.reference} uses prefix '${part.kind.prefix}' but candidate ${other.reference} " +
                    "uses '${other.kind.prefix}'."
        }
        return text?.let { Mismatch(it, part.reference, other.reference) }
    }

    /** Why pin [index] of [part] cannot be the one of [other], null where it can. */
    private fun pinFault(part: Part, other: Part, index: Int): String? {
        val pin = part.pins[index]
        val its = other.pins[index]
        val names = "Pad ${pin.number} of ${part.reference}"
        val around = target.around(other, its)
        val isAlike = reference.around(part, pin).all { joined ->
            joined in around || around.any { it.number == joined.number && joined.part.isLikeKnown(it.part) }
        }
        return when {
            reference.joints(pin) != target.joints(its) ->
                "$names connects to ${reference.joints(pin)} pads, but candidate pad ${its.number} of ${other.reference} " +
                    "connects to ${target.joints(its)}."
            !isAlike -> "$names cannot match candidate pad ${its.number} of ${other.reference} due to differing connectivity."
            else -> null
        }
    }

    /** Whether pads of [part] on one net are on one net in [other] too. */
    private fun isConsistent(part: Part, other: Part): Boolean {
        val own = HashMap<Int, Int>()
        return part.pins.indices.all { i ->
            val net = part.pins[i].net
            val its = other.pins[i].net
            net in open || its in open || own.getOrPut(net) { its } == its
        }
    }

    /** Pairs [first] and then all that are left. */
    private fun pair(first: Int): Boolean {
        val order = byPreference(first)
        for (place in order) {
            if (++tries >= MOST_TRIES) return false
            val mark = struck.size
            val mapped = ArrayList<Int>()
            paired[first] = place
            if (narrow(first, place, mapped) && pairRest()) return true
            paired[first] = -1
            mapped.forEach(nets::remove)
            while (struck.size > mark) {
                val at = struck.removeLast()
                val part = struck.removeLast()
                isAlive[part][at] = true
                alive[part]++
            }
            if (tries >= MOST_TRIES) break
        }
        return false
    }

    private fun pairRest(): Boolean = next().let { it < 0 || pair(it) }

    /** The part with the fewest candidates that is not paired yet; -1 where all are. */
    private fun next(): Int {
        var best = -1
        for (i in parts.indices) {
            if (paired[i] >= 0) continue
            if (alive[i] == 1) return i
            if (best < 0 || alive[i] < alive[best]) best = i
        }
        return best
    }

    /** Strikes out what the pair rules out. False where it leaves a part without candidates. */
    private fun narrow(part: Int, place: Int, mapped: MutableList<Int>): Boolean {
        val chosen = candidates[part][place]
        for ((other, at) in partsWith[chosen]) if (other != part && paired[other] < 0 && !strike(other, at, null)) return false
        val pins = parts[part].pins
        val its = others[chosen].pins
        for (i in pins.indices) {
            val net = pins[i].net
            if (net in open || its[i].net in open || net in nets) continue
            nets[net] = its[i].net
            mapped += net
            if (!partsOnNet.getValue(net).all { paired[it] >= 0 || strikeOffNet(it, net) }) return false
        }
        return true
    }

    /** Strikes the candidates of part [other] that do not fit what [net] is paired with. Returns whether any are left. */
    private fun strikeOffNet(other: Int, net: Int): Boolean = candidates[other].indices.all { at ->
        val fault = if (isAlive[other][at]) netFault(parts[other], others[candidates[other][at]], net) else null
        fault == null || strike(other, at, fault)
    }

    /** Strikes out a candidate of [part]. False where it was the last. */
    private fun strike(part: Int, place: Int, fault: Pair<Pin, Pin>?): Boolean {
        if (!isAlive[part][place]) return true
        isAlive[part][place] = false
        struck.add(part)
        struck.add(place)
        if (--alive[part] > 0) return true
        if (faults.isEmpty()) explain(part, fault)
        return false
    }

    /** The first pads of [part] and [other] that are on [net] in the one and not on its counterpart in the other. */
    private fun netFault(part: Part, other: Part, net: Int): Pair<Pin, Pin>? {
        for (i in part.pins.indices) {
            val its = other.pins[i]
            if (part.pins[i].net == net && its.net !in open && its.net != nets[net]) return part.pins[i] to its
        }
        return null
    }

    /** Notes why no candidate of [part] is left. */
    private fun explain(part: Int, last: Pair<Pin, Pin>?) {
        val own = parts[part]
        for (candidate in candidates[part]) {
            val other = others[candidate]
            val fault = own.pins.firstNotNullOfOrNull { pin -> if (pin.net in nets) netFault(own, other, pin.net) else null } ?: continue
            val text = "Pad ${fault.first.number} of ${own.reference} is on net ${netName(fault.first.net)} but its match in candidate " +
                "${other.reference} is on net ${netName(fault.second.net)}."
            faults += Mismatch(text, own.reference, other.reference)
        }
        if (faults.isEmpty() && last == null) faults += Mismatch("No compatible component found in the target area.", own.reference)
    }

    /**
     * The candidates of [part] that are left, the best first. That is one that shares more of the end of its path in the schematic
     * than all others, or else the only one with the same value.
     */
    private fun byPreference(part: Int): List<Int> {
        val left = candidates[part].indices.filter { isAlive[part][it] }
        if (left.size < 2) return left
        val own = parts[part].footprint
        fun footprint(place: Int) = others[candidates[part][place]].footprint
        val shared = left.map { own.origin.path.sharedEnd(footprint(it).origin.path) }
        val most = shared.max()
        val byPath = if (most > 0 && shared.count { it == most } == 1) left[shared.indexOf(most)] else null
        val best = byPath ?: left.filter { own.value.isNotEmpty() && footprint(it).value == own.value }.singleOrNull() ?: return left
        return listOf(best) + (left - best)
    }

    private companion object {
        const val MOST_TRIES = 10_000
        const val SAME_NAME = 3
        const val SAME_KIND = 2
        const val LIKE_NAME = 1
    }
}

/** How many steps at their ends two paths have in common. */
internal fun UuidPath.sharedEnd(other: UuidPath): Int {
    val most = minOf(steps.size, other.steps.size)
    return (1..most).firstOrNull { steps[steps.size - it] != other.steps[other.steps.size - it] }?.minus(1) ?: most
}

private val Part.sourceName: String get() = kind.source.nameOrNone

private val LibraryId.nameOrNone: String get() = if (isEmpty) "(no library ID)" else toString()

/** How many parts use each footprint. */
private class PartCounts(parts: List<Part>) {
    val users: Map<String, List<String>> = parts.groupBy({ it.sourceName }, { it.reference }).mapValues { it.value.sorted() }
        .entries.sortedBy { it.key }.associate { it.key to it.value }
    val sources: Map<String, String> = parts.groupBy { it.reference }.filterValues { it.size == 1 }
        .mapValues { it.value.single().sourceName }

    /** What is wrong where [target] does not have as many parts of each kind. */
    fun differences(target: PartCounts): List<Mismatch> {
        if (users.mapValues { it.value.size } == target.users.mapValues { it.value.size }) return emptyList()
        val changed = sources.keys.sorted().mapNotNull { reference ->
            val own = sources.getValue(reference)
            val other = target.sources[reference]?.takeIf { it != own } ?: return@mapNotNull null
            Mismatch("$reference uses footprint '$own' in the reference area but '$other' in the target area.", reference, reference)
        }
        val swapped = listOf(users.keys - target.users.keys, target.users.keys - users.keys).mapNotNull { it.singleOrNull() }
            .takeIf { it.size == 2 && users.getValue(it[0]).size <= MOST_NAMED && target.users.getValue(it[1]).size <= MOST_NAMED }
        val named = ArrayList<Mismatch>()
        val counted = ArrayList<Mismatch>()
        if (swapped != null) {
            val (own, other) = swapped
            val text = "Footprint '$own' in the reference area (${users.getValue(own).joinToString()}) appears as '$other' in the " +
                "target area (${target.users.getValue(other).joinToString()})."
            named += Mismatch(text)
        }
        for (source in users.keys + (target.users.keys - users.keys)) {
            val here = users[source].orEmpty()
            val there = target.users[source].orEmpty()
            if (here.size == there.size || swapped?.contains(source) == true) continue
            val only = here.ifEmpty { there }
            if ((here.isEmpty() || there.isEmpty()) && only.size <= MOST_NAMED) {
                val (with, without) = if (here.isEmpty()) "target" to "reference" else "reference" to "target"
                named +=
                    Mismatch("Footprint '$source' is used by ${only.joinToString()} in the $with area but by nothing in the $without area.")
            } else {
                counted += Mismatch("Footprint '$source': ${here.size} in the reference area, ${there.size} in the target area.")
            }
        }
        return changed + named + counted
    }

    private companion object {
        const val MOST_NAMED = 12
    }
}
