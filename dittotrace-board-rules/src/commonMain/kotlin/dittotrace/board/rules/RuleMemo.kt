package dittotrace.board.rules

import dittotrace.board.ItemKey
import dittotrace.board.rules.RuleFunctions.Selector
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.RowIndex
import dittotrace.geometry.deflate
import dittotrace.geometry.forgetArcs
import dittotrace.model.LayerSet
import dittotrace.model.matchesWildcards

/** Remembers what was asked of [facts], for one thread. Where the board [isPlanned], ways between pads count that are not laid yet. */
class RuleMemo(
    val facts: BoardFacts,
    internal val isPlanned: Boolean = false,
    internal val isFilled: (ZoneItem) -> Boolean = { it.item.isFilled },
) {
    private data class Asked(val item: ItemKey, val selector: String, val layer: Int, val kind: Int)

    private val answers = HashMap<Selector, HashMap<Asked, Boolean>>()
    private val layers = HashMap<String, LayerSet>()
    private val areas = HashMap<String, List<ZoneItem>>()
    private val shrunkAreas = HashMap<ItemKey, RowIndex>()
    private val routes = HashMap<Pair<String, String>, Set<ItemKey>>()
    private val padRoutes by lazy(LazyThreadSafetyMode.NONE) { PadRoutes(facts.connectivity.value, isPlanned) }

    /**
     * What [answer] says of an item, asked once for each layer and kind of constraint. Items that are not on the board have a
     * negative handle and are asked each time.
     */
    internal fun remembered(function: Selector, question: RuleQuestion, item: ItemKey, selector: String, answer: () -> Boolean): Boolean {
        if (item.handle < 0) return answer()
        // The hole of an item is asked about under a kind of its own.
        val kind = (question.kind?.ordinal ?: -1) * 2 + if (question.isAboutHole) 1 else 0
        return answers.getOrPut(function, ::HashMap).getOrPut(Asked(item, selector, question.layer.id, kind)) { answer() }
    }

    internal fun layers(pattern: String): LayerSet = layers.getOrPut(pattern) { facts.layers(pattern) }

    /** The areas with a name that [pattern] fits. */
    internal fun areas(pattern: String): List<ZoneItem> =
        areas.getOrPut(pattern) { facts.zones.filter { matchesWildcards(pattern, it.item.name) } }

    /** The outline of [area] a little smaller, so that what only touches it is outside. */
    internal fun shrunk(area: ZoneItem): RowIndex = shrunkAreas.getOrPut(area.key) {
        val outline = area.outline.copy()
        outline.forgetArcs()
        outline.deflate(TOUCH, CornerStyle.SPIKED, ERROR)
        RowIndex(outline)
    }

    internal fun routes(from: String, to: String): Set<ItemKey> = routes.getOrPut(from to to) { padRoutes.between(from, to) }

    companion object {
        /** How far shapes can overlap and still count as touching, in nanometres. */
        internal const val TOUCH = 500
        internal const val ERROR = 5_000
    }
}
