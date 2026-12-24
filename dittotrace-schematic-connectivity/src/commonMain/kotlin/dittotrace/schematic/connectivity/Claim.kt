package dittotrace.schematic.connectivity

import dittotrace.model.Uuid
import dittotrace.model.UuidPath

/** A sheet where it is shown, for the nets there. There is one for each path, so they are told apart by what they are. */
class NetPlace internal constructor(val path: UuidPath) : Comparable<NetPlace> {
    override fun compareTo(other: NetPlace): Int = if (this === other) 0 else path.compareTo(other.path)

    override fun toString(): String = path.toString()
}

/** An item on one of the sheets that show it. */
data class PlacedId(val place: NetPlace, val id: Uuid) : Comparable<PlacedId> {
    override fun compareTo(other: PlacedId): Int = id.compareTo(other.id).let { if (it != 0) it else place.compareTo(other.place) }
}

/** What gives a net its name, from the weakest on. */
enum class NameSource {
    PIN,
    SHEET_PIN,
    HIERARCHICAL_LABEL,
    LOCAL_LABEL,

    /** A power input of a symbol that names nets on its own sheet. */
    LOCAL_POWER,

    /** The bus that the net is a member of. */
    BUS_MEMBER,
    GLOBAL_POWER,
    GLOBAL_LABEL,
    ;

    /** Whether a person chose the name. */
    val isStrong: Boolean get() = this >= HIERARCHICAL_LABEL

    /** Whether the name is that of one net wherever it is found. */
    internal val isGlobal: Boolean get() = this >= GLOBAL_POWER
    internal val isOfWholeDesign: Boolean get() = this == PIN || isGlobal
}

/** A name that an item wants for its net. */
data class Claim(
    val source: NameSource,
    val item: PlacedId,

    /** The sheet the name belongs to, as it stands before the name; empty for one that holds in the whole design. */
    val path: String,
    val name: String,

    /** The name of the net where only this pin is on it. */
    val nameAlone: String = name,

    /** How many sheets lead to that of the name. */
    val depth: Int = 0,
    val isOfGlobalPower: Boolean = false,
    val isOfLocalPower: Boolean = false,
    val isOutput: Boolean = false,

    /** The nets of the bus that the name stands for; null for a net. */
    val bus: BusSchema? = null,

    /** The inside of the sheet whose pin this is. */
    val inside: NetPlace? = null,
) {
    val fullName: String = path + name
    private val hasPad = "-Pad" in name

    /** Compares how good two claims are. Of two names the one that comes first is better. */
    internal fun compareStrength(other: Claim): Int {
        var order = source.compareTo(other.source)
        if (order == 0) order = other.depth.compareTo(depth)
        if (order == 0) order = isOfGlobalPower.compareTo(other.isOfGlobalPower)
        if (order == 0) order = isOfLocalPower.compareTo(other.isOfLocalPower)
        if (order == 0) order = isOutput.compareTo(other.isOutput)
        if (order == 0) order = other.hasPad.compareTo(hasPad)
        if (order == 0) order = compareNames(other.fullName, fullName)
        if (order == 0) order = other.item.compareTo(item)
        return order
    }

    internal companion object {
        val BEST_FIRST: Comparator<Claim> = Comparator { a, b -> b.compareStrength(a) }

        /**
         * The global names that some of [subnets] have beside a better one. Their net is not called by them, even where they
         * stand on a sheet higher up.
         */
        fun outranked(subnets: List<Subnet>): Set<String> {
            var names: HashSet<String>? = null
            for (subnet in subnets) {
                val best = subnet.claims.firstOrNull()?.takeIf { it.source.isGlobal } ?: continue
                for (claim in subnet.claims) {
                    if (claim.source.isGlobal && claim.name != best.name) names = (names ?: HashSet()).also { it += claim.name }
                }
            }
            return names ?: emptySet()
        }

        /** The place in [claims] of the one that names the net: the best, or a bus as good that holds all of its nets and more. */
        fun <T> strongest(claims: List<T>, claimOf: (T) -> Claim): Int {
            if (claims.isEmpty()) return -1
            var best = claims.indices.reduce { a, b -> if (claimOf(claims[b]).compareStrength(claimOf(claims[a])) > 0) b else a }
            while (true) {
                val claim = claimOf(claims[best])
                val bus = claim.bus ?: return best
                var wider = -1
                for (i in claims.indices) {
                    val other = claimOf(claims[i])
                    if (other.source != claim.source || other.depth != claim.depth || other.bus?.containsMoreThan(bus) != true) continue
                    if (wider < 0 || other.compareStrength(claimOf(claims[wider])) > 0) wider = i
                }
                if (wider < 0) return best
                best = wider
            }
        }
    }
}

/** By the numbers of their characters, which is the order of their bytes in UTF-8. */
internal fun compareNames(a: String, b: String): Int {
    for (i in 0 until minOf(a.length, b.length)) {
        if (a[i] == b[i]) continue
        return if (a[i].isSurrogate() == b[i].isSurrogate()) {
            a[i].compareTo(b[i])
        } else if (a[i].isSurrogate()) {
            1
        } else {
            -1
        }
    }
    return a.length.compareTo(b.length)
}
