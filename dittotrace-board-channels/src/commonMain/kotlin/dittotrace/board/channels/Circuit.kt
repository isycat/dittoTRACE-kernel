package dittotrace.board.channels

import dittotrace.board.Footprint
import dittotrace.board.Nets
import dittotrace.model.LibraryId
import dittotrace.model.referencePrefix

/** Why the part [reference] cannot stand for [candidate]. Either name is empty where the reason is about whole circuits. */
data class Mismatch(val text: String, val reference: String = "", val candidate: String = "")

/** How the footprints of one circuit pair up with those of another. */
sealed interface CircuitMatch {
    /** The handles of the footprints of the second circuit by those of the first. */
    data class Same(val pairs: Map<Int, Int>) : CircuitMatch

    data class Different(val reasons: List<Mismatch>) : CircuitMatch
}

/** What tells a kind of part from others: what its reference begins with and its footprint. */
internal data class PartKind(val prefix: String, val source: LibraryId) {
    private val isUnnumbered: Boolean get() = prefix.endsWith('*') || prefix.endsWith('?')

    /** Whether parts are named alike, as those of channels are where the channel is in the name. */
    fun isNamedLike(other: PartKind): Boolean {
        if (isUnnumbered || other.isUnnumbered || prefix == other.prefix) return true
        val common = prefix.commonPrefixWith(other.prefix).length
        return common > 0 && listOf(prefix, other.prefix).all { text -> (common until text.length).none { text[it].isLetter() } }
    }

    fun isLike(other: PartKind): Boolean = source == other.source && isNamedLike(other)
}

/** A pad as others see it that are on its net. */
internal data class PinKind(val part: PartKind, val number: String)

internal class Pin(val number: String, val net: Int)

internal class Part(val handle: Int, val footprint: Footprint) {
    val reference: String = footprint.reference
    val kind = PartKind(referencePrefix(reference), footprint.source)
    val pins: List<Pin> = footprint.pads.map { Pin(it.number, it.net) }.sortedBy { it.number }
}

/** The pads on a net, by kind. */
private class NetPins(val size: Int, val kinds: Map<PinKind, Int>) {
    /** The kinds of those that the pad [pin] is joined to. */
    fun around(pin: PinKind): Set<PinKind> = if (kinds.getValue(pin) == 1) kinds.keys - pin else kinds.keys
}

/** Some footprints and how nets join their pads. Nets that are [open] come from outside, so what is on them says nothing. */
class Circuit(footprints: Map<Int, Footprint>, internal val open: Set<Int> = emptySet()) {
    internal val parts: List<Part> = footprints.map { (handle, footprint) -> Part(handle, footprint) }
        .sortedWith(compareByDescending<Part> { it.pins.size }.thenBy { it.reference }.thenBy { it.handle })

    private val nets: Map<Int, NetPins> = HashMap<Int, HashMap<PinKind, Int>>().also { nets ->
        for (part in parts) {
            for (pin in part.pins) {
                if (pin.net == Nets.NONE || pin.net in open) continue
                val kinds = nets.getOrPut(pin.net) { HashMap() }
                kinds[PinKind(part.kind, pin.number)] = (kinds[PinKind(part.kind, pin.number)] ?: 0) + 1
            }
        }
    }.mapValues { (_, kinds) -> NetPins(kinds.values.sum(), kinds) }

    /** To how many pads the pad [pin] is joined. */
    internal fun joints(pin: Pin): Int = nets[pin.net]?.let { it.size - 1 } ?: 0

    internal fun around(part: Part, pin: Pin): Set<PinKind> = nets[pin.net]?.around(PinKind(part.kind, pin.number)).orEmpty()

    /** Pairs the footprints of this circuit up with those of [other], or says why that cannot be. */
    fun match(other: Circuit, netName: (Int) -> String = { "net $it" }): CircuitMatch = CircuitMatcher(this, other, netName).match()

    companion object {
        /**
         * The circuit of [footprints] beside that of [others]. Nets with two pads or more in each are open, as a supply is, and
         * so are those in [open].
         */
        fun beside(footprints: Map<Int, Footprint>, others: Collection<Footprint>, open: Set<Int> = emptySet()): Circuit =
            Circuit(footprints, open + (netsInside(footprints.values) intersect netsInside(others)))

        /** The nets with two pads or more in [footprints]. */
        internal fun netsInside(footprints: Collection<Footprint>): Set<Int> {
            val counts = HashMap<Int, Int>()
            for (footprint in footprints) for (pad in footprint.pads) if (pad.net != Nets.NONE) counts[pad.net] = (counts[pad.net] ?: 0) + 1
            return counts.filterValues { it > 1 }.keys
        }
    }
}
