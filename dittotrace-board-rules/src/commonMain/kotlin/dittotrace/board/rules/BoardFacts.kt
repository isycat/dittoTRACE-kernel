package dittotrace.board.rules

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.ItemKey
import dittotrace.board.Via
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.view.BoardView
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.matchesWildcards
import dittotrace.nets.NetClass
import dittotrace.nets.NetClassFinder
import dittotrace.nets.NetClassSum
import dittotrace.nets.NetClasses
import dittotrace.nets.NetPattern

/** Puts the footprints for which [condition] holds in the component class [name]. A null condition holds for all. */
class ComponentClassRule(val name: String, val condition: RuleCondition?)

/**
 * What rules can ask of a board as a whole. It does not change and can serve many threads, each through a [RuleMemo] of its own.
 * [connectivity] is only asked for by rules about ways from pad to pad.
 */
class BoardFacts(
    val view: BoardView,
    val netClasses: NetClasses = NetClasses(),
    private val componentRules: List<ComponentClassRule> = emptyList(),
    connectivity: Lazy<Connectivity>? = null,
    /** That of the last state before this one whose nets were asked for. */
    private val known: Connectivity? = null,
) {
    val board: Board get() = view.board

    /** The facts of [board], a later state of this one. */
    fun after(board: Board): BoardFacts {
        // It must not hold on to this state, or each state would hold all those before it.
        val known = if (connectivity.isInitialized()) connectivity.value else known
        return BoardFacts(view.of(board), netClasses, componentRules, lazy { known?.after(board) ?: Connectivity.of(board) }, known)
    }

    val variant: String get() = view.texts.variant

    val connectivity: Lazy<Connectivity> = connectivity ?: lazy { Connectivity.of(board) }

    private val classOfNet: Map<Int, NetClassSum> by lazy {
        val ofChains = ArrayList<NetPattern>()
        board.nets.table.forEach { _, net ->
            netClasses.chainNetClasses[net.chain]?.takeIf { it.isNotEmpty() && net.chain.isNotEmpty() }?.let {
                ofChains +=
                    NetPattern(net.name, it)
            }
        }
        val finder = NetClassFinder(netClasses, ofChains)
        HashMap<Int, NetClassSum>().also { map -> board.nets.table.forEach { handle, net -> map[handle] = finder[net.name] } }
    }

    private val defaultClass = NetClassSum(listOf(netClasses.default), netClasses.default)

    fun netName(net: Int): String = board.nets.name(net)

    /** The classes that hold for the nets of the board, each once, the default class before all others. */
    internal val netClassSums: List<NetClassSum> by lazy {
        val others = classOfNet.values.distinctBy { it.name }.filter { it.name != defaultClass.name }
        listOf(defaultClass) + others.sortedWith(compareBy({ it.classes.size }, { it.name }))
    }

    fun netClass(net: Int): NetClassSum = classOfNet[net] ?: defaultClass

    fun layerName(layer: Layer): String = if (layer.isOnBoard) board.layers.name(layer) else ""

    private val classesOfFootprint: Map<Uuid, List<String>> by lazy {
        val memo = RuleMemo(this)
        HashMap<Uuid, List<String>>().also { map ->
            view.forEach { item ->
                if (item !is FootprintItem) return@forEach
                val question = RuleQuestion(memo, item, null, item.item.layer)
                val byRule = componentRules.filter { it.condition?.holds(question) != false }.map { it.name }
                if (byRule.isNotEmpty()) map[item.item.id] = (item.item.componentClasses + byRule).distinct().sorted()
            }
        }
    }

    /** The names of the classes of a footprint, those it brings and those that rules put it in. */
    fun componentClasses(footprint: Footprint): List<String> =
        (if (componentRules.isEmpty()) null else classesOfFootprint[footprint.id]) ?: footprint.componentClasses.distinct().sorted()

    /** The group that an item is a member of, by the id of the item. */
    private val groupOf: Map<Uuid, Group> by lazy {
        val map = HashMap<Uuid, Group>()
        fun add(group: Group) = group.members.forEach { map[it] = group }
        board.items.forEach { _, item ->
            when (item) {
                is Group -> add(item)
                is Footprint -> item.groups.forEach(::add)
                else -> Unit
            }
        }
        map
    }

    /** The groups [item] is in, each in the one that follows. Where it is in none, those of its footprint. */
    internal fun groups(item: PlacedItem): Sequence<Group> {
        val first = groupOf[item.item.id] ?: item.footprint?.let { groupOf[it.id] }
        return generateSequence(first) { groupOf[it.id] }.take(DEEPEST_GROUP)
    }

    val microviaStacks: MicroviaStacks by lazy { MicroviaStacks.of(board) }

    /** All zones and rule areas, those in footprints after the others. */
    val zones: List<ZoneItem> by lazy {
        val own = ArrayList<ZoneItem>()
        val inFootprints = ArrayList<ZoneItem>()
        view.forEach { if (it is ZoneItem) (if (it.parent == null) own else inFootprints) += it }
        own + inFootprints
    }

    private val netTies: Map<ItemKey, Set<Int>> by lazy {
        HashMap<ItemKey, Set<Int>>().also { map ->
            view.forEach { if (it is FootprintItem && it.item.isNetTie) map += tiedNets(it, board.layers.enabled) }
        }
    }

    /** Whether a net tie joins the copper of [item] to a pad of [net]. */
    fun isTied(item: PlacedItem, net: Int): Boolean = item.parent?.item?.isNetTie == true && netTies[item.key]?.contains(net) == true

    private class Courtyards(val items: List<FootprintItem>, val tree: BoxTree)

    private val courtyards: Courtyards by lazy {
        val items = ArrayList<FootprintItem>()
        val boxes = ArrayList<Box>()
        view.forEach { item ->
            if (item !is FootprintItem) return@forEach
            val areas = listOf(item.form.frontCourtyard.area, item.form.backCourtyard.area).filter { it.polygons.isNotEmpty() }
            if (areas.isEmpty()) return@forEach
            items += item
            boxes += areas.map { it.box }.reduce(Box::merged)
        }
        Courtyards(items, BoxTree.of(boxes))
    }

    /** Whether [test] holds for a footprint whose courtyard may touch [box]. */
    internal fun anyCourtyard(box: Box, test: (FootprintItem) -> Boolean): Boolean {
        val known = courtyards
        return known.tree.any(box) { test(known.items[it]) }
    }

    private companion object {
        /** Groups that name each other in a circle are not followed further. */
        const val DEEPEST_GROUP = 100
    }
}

/** What rules ask about: whether a constraint of a [kind] holds between [a] and [b], or for [a] alone, on [layer]. */
class RuleQuestion(
    internal val memo: RuleMemo,
    val a: PlacedItem?,
    val b: PlacedItem?,
    val layer: Layer,
    val kind: ConstraintKind? = null,
    /** Whether the question is about the hole of the items and not about their copper. */
    val isAboutHole: Boolean = false,
    /** Takes what keeps a condition from being answered. */
    internal val problems: MutableList<String>? = null,
) {
    internal val facts: BoardFacts get() = memo.facts

    internal fun with(a: PlacedItem?, b: PlacedItem?) = RuleQuestion(memo, a, b, layer, kind, isAboutHole, problems)

    internal fun swapped() = RuleQuestion(memo, b, a, layer, kind, isAboutHole, problems)

    internal fun report(problem: String) {
        problems?.add(problem)
    }
}

/** Whether [net] is the one of a pair whose name ends in a `+` or a `P`. */
fun BoardFacts.isPositive(net: Int): Boolean = PairName.of(netName(net))?.isPositive == true

/** The other net of the pair that [net] is one of; null where it is in none. */
fun BoardFacts.partner(net: Int): Int? = PairName.of(netName(net))?.let { board.nets.find(it.partner) }

/** The layers that [pattern] fits by a name they have in KiCad or on this board. */
fun BoardFacts.layers(pattern: String): LayerSet = LayerSet.of(
    LayerSet.ALL.filter { matchesWildcards(pattern, it.fileName) || matchesWildcards(pattern, layerName(it)) },
)

internal fun BoardFacts.layer(layer: Layer): RuleValue = RuleValue.OnLayer(layer, layerName(layer))

/** The width of the holes of vias of [kind]. */
fun NetClass.drill(kind: Via.Kind): Int? = when (kind) {
    Via.Kind.MICRO -> microviaDrill
    Via.Kind.BURIED -> buriedViaDrill ?: viaDrill
    else -> viaDrill
}

/** The width of the hole of [via], which its net class sets where it has none of its own. */
fun BoardFacts.drill(via: ViaItem): Int {
    if (via.item.drill > 0) return via.item.drill
    return netClass(via.net).values.drill(via.item.kind) ?: 0
}
