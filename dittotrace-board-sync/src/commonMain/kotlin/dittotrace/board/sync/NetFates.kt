package dittotrace.board.sync

import dittotrace.model.UuidPath
import dittotrace.model.isGeneratedNetName

/** A pin of the part at [part], by the [number] of its pads. Pads of it that are not joined to each other are told apart by [index]. */
internal data class PinKey(val part: UuidPath, val number: String, val index: Int = 0)

/** A net of a board, as much of it as says what becomes of it. */
internal class BoardNet(
    val handle: Int,
    val name: String,

    /** Whether it is the board's own on purpose, and no net of the schematic. */
    val isOwn: Boolean = false,

    /** How many tracks, vias, areas and shapes are on it. */
    val copperCount: Int = 0,

    /** Whether something goes by which net it is and not by its pads, such as an area. */
    hasLoose: () -> Boolean = { false },
) {
    val hasLoose: Boolean by lazy(LazyThreadSafetyMode.NONE, hasLoose)
}

/** What only a person can say about a net of a board. */
internal sealed interface NetDoubt {
    /** The handle of the net. */
    val net: Int

    /** The net was split, and more than one of [successors] could be the one it was. */
    data class Split(override val net: Int, val successors: List<String>) : NetDoubt

    /** None of its parts is left, and there is a new net that is called the same. */
    data class SameName(override val net: Int, val name: String) : NetDoubt

    /** It is the board's own, and the schematic has a net that is called the same. */
    data class OwnName(override val net: Int, val name: String) : NetDoubt
}

/** What became of the nets of a board in its schematic. */
internal class NetFates(
    /** The net of the schematic that a net of the board is now, by handle. */
    val heirs: Map<Int, String>,

    /** The handle that each net of the schematic goes on with. Those that are not here are new. */
    val handles: Map<String, Int>,

    /** The nets that are one with another now, and the one that stays. */
    val merged: Map<Int, Int>,

    /** The nets that the schematic no longer has. */
    val left: List<Int>,
    val doubts: List<NetDoubt>,

    val open: OpenNets,
)

/** The nets that only say of one pin that it is open: those of the board by handle, and those of the schematic. */
internal class OpenNets(val before: Set<Int>, val now: Set<String>)

/**
 * What became of [nets], going by their pins. [taken] has the net that each pin was on when the board last matched, [wanted] the one
 * that the schematic has it on now, or null for a pin that is joined to nothing. A pin of a part that is gone is not in [wanted].
 * [names] are all nets of the schematic. What a person said that a net is, or that it is none, is in [answers].
 */
internal fun netFates(
    nets: List<BoardNet>,
    taken: Map<PinKey, Int>,
    wanted: Map<PinKey, String?>,
    names: Set<String>,
    answers: Map<Int, String?> = emptyMap(),
): NetFates = NetMatching(nets, taken, wanted, names, answers).fates()

private class NetMatching(
    private val nets: List<BoardNet>,
    taken: Map<PinKey, Int>,
    private val wanted: Map<PinKey, String?>,
    private val names: Set<String>,
    private val answers: Map<Int, String?>,
) {
    private val byHandle = nets.associateBy { it.handle }
    private val pinsBefore: Map<Int, List<PinKey>> = taken.keys.groupBy(taken::getValue)
    private val pinsNow: Map<String, List<PinKey>> = wanted.keys.filter { wanted[it] != null }.groupBy { wanted.getValue(it)!! }

    /** The pins of a net that are there on both sides. */
    private val kept: Map<Int, List<PinKey>> = pinsBefore.mapValues { (_, pins) -> pins.filter { it in wanted } }

    /** The nets that only say of one pin that it is open, or would if the parts that are gone had been taken off. They count as none. */
    private val openBefore: Set<Int> = nets.filter { net ->
        isOpen(net.name, kept[net.handle]?.ifEmpty { pinsBefore[net.handle] })
    }.mapTo(HashSet()) { it.handle }
    private val openNow: Set<String> = pinsNow.keys.filterTo(HashSet()) { isOpen(it, pinsNow[it]) }

    /** How many pins of a net are on each net of the schematic now. */
    private val shares: Map<Int, Map<String, Int>> = kept.filterKeys(::isMatched).mapValues { (_, pins) ->
        pins.mapNotNull(::joined).groupingBy { it }.eachCount()
    }

    /** The net that has more than half of the pins of a net. */
    private val main: Map<Int, String> = HashMap<Int, String>().also { map ->
        for ((net, counts) in shares) {
            counts.entries.find { it.value * 2 > kept.getValue(net).size }?.let { map[net] = it.key }
        }
    }
    private val withAncestors: Set<String> = shares.values.flatMapTo(HashSet()) { it.keys }
    private val doubts = ArrayList<NetDoubt>()

    private fun isOpen(name: String, pins: List<PinKey>?) = pins?.size == 1 && isGeneratedNetName(name)

    private fun isMatched(net: Int) = net !in openBefore && byHandle[net]?.isOwn == false

    private fun joined(pin: PinKey): String? = wanted[pin]?.takeIf { it !in openNow }

    fun fates(): NetFates {
        val heirs = LinkedHashMap<Int, String>()
        for (net in nets) {
            if (net.isOwn) {
                if (net.name in names) doubts += NetDoubt.OwnName(net.handle, net.name)
            } else {
                heirOf(net)?.let { heirs[net.handle] = it }
            }
        }
        val handles = HashMap<String, Int>()
        val merged = HashMap<Int, Int>()
        for ((name, olds) in heirs.keys.groupBy(heirs::getValue)) {
            val stays = olds.map(byHandle::getValue)
                .minWith(compareBy({ it.name != name }, { -it.copperCount }, { it.name })).handle
            handles[name] = stays
            for (old in olds) if (old != stays) merged[old] = stays
        }
        val doubtful = doubts.mapTo(HashSet()) { it.net }
        val left = nets.filter { !it.isOwn && it.handle !in heirs && it.handle !in doubtful }.map { it.handle }
        return NetFates(heirs, handles, merged, left, doubts, OpenNets(openBefore, openNow))
    }

    private fun heirOf(net: BoardNet): String? {
        val pins = kept[net.handle].orEmpty()
        return when {
            net.handle in answers -> answers[net.handle]
            pins.isEmpty() -> heirByName(net)
            net.handle in openBefore -> wanted[pins.single()]?.takeIf { it in openNow }
            else -> heirByPins(net, shares[net.handle].orEmpty())
        }
    }

    /** The one of [successors], which have pins of [net], that it is now. */
    private fun heirByPins(net: BoardNet, successors: Map<String, Int>): String? {
        val byPins = main[net.handle]
        val named = net.name.takeIf { it in successors }
        // Where another net has the name now, some pins only came along with it.
        val byName = named?.takeIf { name -> name != byPins && main.none { it.key != net.handle && it.value == name } }
        return when {
            successors.isEmpty() -> null
            byPins != null && byName == null -> byPins
            byPins == null && named != null -> byName
            net.hasLoose -> {
                val mostPinsFirst = compareBy<String>({ -successors.getValue(it) }, { it != net.name }, { it })
                doubts += NetDoubt.Split(net.handle, successors.keys.sortedWith(mostPinsFirst))
                null
            }
            else -> successors.entries.minWith(compareBy({ -it.value }, { it.key })).key
        }
    }

    /** A net without any pin to go by can only be the one of its name, and only where no other net is that. */
    private fun heirByName(net: BoardNet): String? {
        if (net.name !in names || net.name in withAncestors) return null
        if (net.copperCount == 0) return net.name
        doubts += NetDoubt.SameName(net.handle, net.name)
        return null
    }
}
