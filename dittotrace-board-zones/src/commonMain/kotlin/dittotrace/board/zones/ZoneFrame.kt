package dittotrace.board.zones

import dittotrace.board.Zone
import dittotrace.board.ZoneStyle
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.hasUserRules
import dittotrace.board.rules.strictest
import dittotrace.board.view.BoardOutline
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.chamfered
import dittotrace.geometry.collides
import dittotrace.geometry.filleted
import dittotrace.geometry.forgetArcs
import dittotrace.geometry.inflate
import dittotrace.geometry.intersect
import dittotrace.geometry.subtract
import dittotrace.geometry.unite
import dittotrace.model.Layer
import dittotrace.work.mapInParallel
import kotlin.math.max
import kotlin.math.min

/** What is added to each clearance, so that rounding does not make it too small. */
internal const val MARGIN = 500

/** How far copper may be off without being a fault. */
internal const val TOLERANCE = 500

internal val ZoneItem.isTeardrop: Boolean get() = item.teardrop != null
internal val ZoneItem.isRuleArea: Boolean get() = item.rule != null

/** Whether this zone is filled before [other], and [other] keeps off it. */
internal fun ZoneItem.isBefore(other: ZoneItem): Boolean {
    if (isTeardrop != other.isTeardrop) return isTeardrop
    if (item.priority != other.item.priority) return item.priority > other.item.priority
    if (item.id != other.item.id) return item.id > other.item.id
    return net > other.net
}

private fun Zone.Teardrop?.isCorner(style: ZoneStyle): Boolean = this == null && style.corners != ZoneStyle.Corners.SHARP

private fun PolygonSet.withoutArcs(): PolygonSet = copy().also { it.forgetArcs() }

private val CLEARANCES = listOf(
    ConstraintKind.CLEARANCE,
    ConstraintKind.PHYSICAL_CLEARANCE,
    ConstraintKind.PHYSICAL_HOLE_CLEARANCE,
    ConstraintKind.HOLE_CLEARANCE,
    ConstraintKind.EDGE_CLEARANCE,
    ConstraintKind.HOLE_TO_HOLE,
)

private const val WIDEST_CLEARANCE = 500_000_000

/** The largest clearance that a rule or a setting asks for. */
internal fun widestRule(book: RuleBook): Int {
    val least = book.settings.least
    val asked = CLEARANCES.maxOf { book.strictest(it)?.second?.limits?.least ?: 0 }
    return min(maxOf(maxOf(least.clearance, least.holeClearance, least.holeToHole), least.edgeClearance, asked), WIDEST_CLEARANCE)
}

/** The largest clearance that anything on the board asks for. */
internal fun widestClearance(book: RuleBook): Int {
    var widest = maxOf(widestRule(book), book.facts.zones.maxOfOrNull { it.item.style.clearance } ?: 0)
    book.facts.view.forEach { item ->
        if (item is PadItem) widest = maxOf(widest, item.item.clearance ?: item.footprint?.overrides?.clearance ?: 0)
    }
    return widest
}

/** What the fills of the [poured] zones have in common. It does not change and serves many threads. */
internal class ZoneFrame(val book: RuleBook, val rings: ZoneRings, val poured: Set<ZoneItem>) {
    val facts: BoardFacts = book.facts
    val maxError: Int = book.settings.maxError

    /** All zones, those of footprints last, and the numbers of those on a layer. */
    val zones: List<ZoneItem> = facts.zones
    private val onLayer = HashMap<Layer, List<ZoneItem>>()
    private val outline = BoardOutline.of(facts.board, maxError)

    /** The area of the board, or a box about what is on it where its edge is not closed. */
    val area: PolygonSet = if (outline.isWhole && outline.area.isNotEmpty()) outline.area else PolygonSet(usedBox())
    val isWhole: Boolean get() = outline.isWhole
    private val outlines: Map<ZoneItem, PolygonSet> = zones.associateWith { it.outline.withoutArcs() }

    val pads: List<PadItem>
    val footprints: List<FootprintItem>
    val padTree: BoxTree

    /** The largest clearance that anything asks for. */
    val widestRule: Int
    val widest: Int
    private val before: Map<ZoneItem, Set<ZoneItem>>

    init {
        val pads = ArrayList<PadItem>()
        val footprints = ArrayList<FootprintItem>()
        facts.view.forEach { item ->
            if (item is PadItem) pads += item
            if (item is FootprintItem) footprints += item
        }
        this.pads = pads
        this.footprints = footprints
        padTree = BoxTree.of(pads.map { it.box })
        for (zone in zones) for (layer in zone.layers) onLayer[layer] = onLayer[layer].orEmpty() + zone
        widestRule = widestRule(book)
        widest = widestClearance(book)
        val copper = zones.filter { !it.isRuleArea && it.hasArea }
        before = mapInParallel(copper.size) { i -> copper.filterTo(HashSet()) { mayMeet(copper[i], it) } }.withIndex()
            .associate { (i, others) -> copper[i] to others }
    }

    /** The box of the edges of the board, or of all that is on it where there are none. */
    private fun usedBox(): Box {
        var edges = Box.EMPTY
        var all = Box.EMPTY
        facts.view.forEach { item ->
            if (item is DrawnItem && Layer.EDGE_CUTS in item.layers) edges = edges.merged(item.box)
            all = all.merged(item.box)
        }
        val box = if (edges.width > 0 && edges.height > 0) edges else all
        return if (box.width == 0L || box.height == 0L) box.inflated(LEAST_REACH) else box
    }

    fun zonesOn(layer: Layer): List<ZoneItem> = onLayer[layer].orEmpty()

    fun outlineOf(zone: ZoneItem): PolygonSet = outlines.getValue(zone)

    /** Whether the fill of [zone] has to keep off that of [other], a zone of another net that goes first. */
    fun hasToAvoid(zone: ZoneItem, other: ZoneItem): Boolean = before[zone]?.contains(other) == true

    private fun mayMeet(zone: ZoneItem, other: ZoneItem): Boolean {
        if (other === zone || zone.net == other.net) return false
        if (!other.isBefore(zone) || !zone.layers.intersects(other.layers)) return false
        val reach = widest + MARGIN + maxError + zone.item.style.minWidth +
            if (book.settings.keepsOuterFillets) cornerReach(zone) + cornerReach(other) else 0
        return zone.box.inflated(reach).intersects(other.box) && outlineOf(zone).collides(outlineOf(other), reach)
    }

    private fun cornerReach(zone: ZoneItem) = zone.item.style.let { if (it.corners == ZoneStyle.Corners.SHARP) 0 else it.cornerRadius }

    private fun PolygonSet.smoothed(zone: Zone): PolygonSet = when {
        !zone.teardrop.isCorner(zone.style) -> this
        zone.style.corners == ZoneStyle.Corners.CHAMFERED -> chamfered(zone.style.cornerRadius)
        else -> filleted(zone.style.cornerRadius, maxError)
    }

    /** The outline of a zone with its corners cut or rounded, and the same with a strip into the zones of its net about it. */
    class Smoothed(val area: PolygonSet, val withApron: PolygonSet)

    fun smoothed(zone: ZoneItem, layer: Layer): Smoothed {
        val flat = outlineOf(zone)
        val keepsOuter = book.settings.keepsOuterFillets && zone.item.teardrop.isCorner(zone.item.style)
        val limit = if (keepsOuter) flat.copy().smoothed(zone.item).also { it.unite(flat) } else flat
        val joined = flat.copy()
        addNeighbours(zone, layer, joined)
        if (isWhole) joined.intersect(area)
        val smooth = joined.copy().smoothed(zone.item)
        val apron = limit.copy()
        apron.inflate(zone.item.style.minWidth, CornerStyle.ROUNDED, maxError)
        if (!book.settings.keepsOuterFillets) apron.intersect(joined)
        val withApron = smooth.copy().also { it.intersect(apron) }
        smooth.intersect(limit)
        return Smoothed(smooth, withApron)
    }

    /** Adds the zones of the same net that touch [zone], so that corners on the seam are not rounded. */
    private fun addNeighbours(zone: ZoneItem, layer: Layer, target: PolygonSet) {
        val box = zone.box.inflated(REACH)
        val near = zonesOn(layer).filter { it !== zone && it.isPlainCopper() && it.box.intersects(box) }
        val others = near.filter { it.net != zone.net }
        for (neighbour in near) {
            if (neighbour.net != zone.net || !zone.outline.collides(neighbour.outline, 0)) continue
            // A zone of another net can lie between the two.
            val between = PolygonSet()
            for (other in others) if (other.isBefore(neighbour) && other.box.intersects(neighbour.box)) between.unite(outlineOf(other))
            val isCutOff = between.isNotEmpty() && outlineOf(zone).copy().also { it.subtract(between) }.isEmpty()
            if (!isCutOff) target.unite(outlineOf(neighbour))
        }
    }

    private fun ZoneItem.isPlainCopper() = parent == null && !isRuleArea && !isTeardrop

    /** Whether some of the fill can be off the board. */
    fun canLeaveBoard(zone: ZoneItem): Boolean = !isWhole || zone.item.teardrop.isCorner(zone.item.style)

    fun isUserRuled(kind: ConstraintKind): Boolean = book.hasUserRules(kind)

    private companion object {
        const val REACH = 1000
        const val LEAST_REACH = 1_000_000
    }
}
