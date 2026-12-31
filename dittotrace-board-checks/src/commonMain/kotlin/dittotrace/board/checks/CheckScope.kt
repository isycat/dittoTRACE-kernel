package dittotrace.board.checks

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.ReferencePoint
import dittotrace.board.Track
import dittotrace.board.UnusedRings
import dittotrace.board.Via
import dittotrace.board.ZoneFill
import dittotrace.board.clearedWidth
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.find
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.RuleSettings
import dittotrace.board.rules.strictest
import dittotrace.board.rules.widest
import dittotrace.board.view.BoardOutline
import dittotrace.board.view.BoardView
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PictureForm
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.DrawingSheet
import dittotrace.geometry.AreaIndex
import dittotrace.geometry.Point
import dittotrace.geometry.Rectangle
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Lookup
import dittotrace.nets.NetClass
import kotlin.math.max

/** What all checks of one state of a board share. It does not change, and serves all threads. */
internal class CheckScope(val book: RuleBook, val surroundings: BoardSurroundings, private var older: CheckScope? = null) {
    val frame: DrawingSheet? get() = surroundings.frame
    val facts: BoardFacts get() = book.facts
    val settings: RuleSettings get() = book.settings
    val view: BoardView get() = facts.view
    val board: Board get() = facts.board
    val connectivity: Connectivity by lazy { facts.connectivity.value }

    /** The items that are not what they were in the state before, with their parts, as they were and as they are. */
    val changed: List<PlacedItem> = older?.let { before -> changedSince(before.view) }.orEmpty()

    private fun changedSince(before: BoardView): List<PlacedItem> {
        val states = ArrayList<PlacedItem>()
        view.changesSince(before) { _, old, new ->
            for (state in listOfNotNull(old, new)) {
                states += state
                if (state is FootprintItem) states += state.parts
            }
        }
        return states
    }

    /** The layers of copper that the board has. */
    val copper: LayerSet = board.layers.enabled.copper

    /** The area of the board, or null where its edge does not close. */
    val outline: AreaIndex? get() = outlineOnDemand.value

    private val outlineOnDemand: Lazy<AreaIndex?> = lazy {
        val same = older?.takeIf(::hasEdgeOf)
        if (same != null) same.outline else makeOutline()
    }

    private fun hasEdgeOf(older: CheckScope): Boolean {
        var isSame = true
        view.changesSince(older.view) { _, before, after -> if (before.isOfEdge || after.isOfEdge) isSame = false }
        return isSame
    }

    internal val PlacedItem?.isOfEdge: Boolean get() = when (this) {
        null -> false
        is FootprintItem -> parts.any { Layer.EDGE_CUTS in it.layers }
        else -> Layer.EDGE_CUTS in layers
    }

    private fun makeOutline(): AreaIndex? = BoardOutline.of(board).takeIf {
        it.isWhole && it.area.polygons.isNotEmpty()
    }?.let { AreaIndex(it.area) }

    private val fills: Map<ZoneFill, Lazy<AreaIndex>> = HashMap<ZoneFill, Lazy<AreaIndex>>().also { map ->
        for (zone in facts.zones) {
            for (fill in zone.item.fills.values) {
                map[fill] =
                    older?.fills?.get(fill) ?: lazy { AreaIndex(fill.polygons) }
            }
        }
    }

    /** What the libraries have for each footprint. What is known in the older state is not asked again. */
    val libraryFootprints: Map<LibraryId, Lazy<Lookup<Footprint>>> = HashMap<LibraryId, Lazy<Lookup<Footprint>>>().also { found ->
        val libraries = surroundings.libraries ?: return@also
        val known = older?.takeIf { it.surroundings.libraries === libraries }?.libraryFootprints
        board.items.forEach { _, item ->
            if (item is Footprint) found.getOrPut(item.source) { known?.get(item.source) ?: lazy { libraries.find(item.source) } }
        }
    }

    /** How long the nets are that rules ask it of. */
    val routes: Routes get() = routesOnDemand.value

    private val routesOnDemand = lazy { Routes.of(this, older?.takeIf(::hasSameRules)) }

    val pairs: NetPairs get() = pairsOnDemand.value

    private val pairsOnDemand = lazy { NetPairs.of(this, older?.takeIf(::hasSameRules)) }

    /** The ways between nets over the surface of the board that are too short, by the layer they are on. */
    val creepages: Map<Layer, List<Creepage>> get() = creepagesOnDemand.value

    private val creepagesOnDemand = lazy { CreepageCheck.find(this, older?.takeIf(::hasSameRules)) }

    /** Takes over what the older state knew, and lets go of that state, which else would hold the one before it, and so on. */
    fun settle() {
        val older = older ?: return
        if (older.outlineOnDemand.isInitialized()) outlineOnDemand.value
        if (older.routesOnDemand.isInitialized()) routesOnDemand.value
        if (older.pairsOnDemand.isInitialized()) pairsOnDemand.value
        if (older.creepagesOnDemand.isInitialized()) creepagesOnDemand.value
        this.older = null
    }

    fun hasSameRules(other: CheckScope): Boolean = book.userRules === other.book.userRules && settings.copy(
        exclusions = emptyList(),
    ) == other.settings.copy(exclusions = emptyList()) &&
        facts.netClasses === other.facts.netClasses && board.nets === other.board.nets && board.layers == other.board.layers &&
        board.setup == other.board.setup

    /** The copper of [zone] on [layer], for asking what is near it. */
    fun fill(zone: ZoneItem, layer: Layer): AreaIndex? = zone.item.fills[layer]?.let(fills::getValue)?.value

    /** At least as much as any item keeps clear by itself. */
    private val widestOwnClearance: Int = widest(older, older?.widestOwnClearance) { it.ownClearance }

    private val widestOwnOpening: Int = widest(older, older?.widestOwnOpening) { it.ownOpening }

    /** At least as far as any opening of the solder mask goes beyond its copper. */
    val widestOpening: Int = maxOf(widestOwnOpening, board.setup.maskExpansion, book.widest(ConstraintKind.MASK_EXPANSION))

    /** The most of [sizeOf] of all items, or something above it, where [known] holds for the [older] state. */
    private inline fun widest(older: CheckScope?, known: Int?, crossinline sizeOf: (PlacedItem) -> Int): Int {
        var widest = known ?: 0
        if (older == null) {
            view.forEach { widest = max(widest, sizeOf(it)) }
        } else {
            view.changesSince(older.view) { _, _, after ->
                widest = max(widest, after?.let(sizeOf) ?: 0)
                (after as? FootprintItem)?.parts?.forEach { widest = max(widest, sizeOf(it)) }
            }
        }
        return widest
    }

    /** Whether [PhysicalClearanceCheck] has something to look around. Where it had, it is taken to have until the rules change. */
    val hasPhysicalLeads: Boolean by lazy {
        val known = older?.takeIf(::hasSameRules)
        val judge = Judge(book)
        fun leads(item: PlacedItem) = PhysicalClearanceCheck.leads(item, judge)
        var isFound = known?.hasPhysicalLeads == true
        if (known == null) {
            view.forEach { isFound = isFound || leads(it) }
        } else if (!isFound) {
            view.changesSince(known.view) { _, _, after ->
                isFound = isFound || (after != null && (leads(after) || (after is FootprintItem && after.parts.any(::leads))))
            }
        }
        isFound
    }

    private val PlacedItem.ownOpening: Int get() = when (val item = item) {
        is Pad -> item.maskMargin
        is Footprint -> item.overrides.maskMargin
        is Track -> item.maskMargin
        is BoardShape -> item.maskMargin
        else -> null
    } ?: 0

    private val PlacedItem.ownClearance: Int get() = when (this) {
        is PadItem -> max(item.clearance ?: 0, item.stack.shapes.values.maxOf { it.clearance ?: 0 })
        is ZoneItem -> item.style.clearance
        is FootprintItem -> item.overrides.clearance ?: 0
        else -> 0
    }

    /** The most that rules, or items by themselves, ask for in a [kind]. */
    fun reach(kind: ConstraintKind): Int {
        val least = book.strictest(kind)?.second?.limits?.least ?: 0
        return if (kind in OWN_KINDS) max(least, widestOwnClearance) else least
    }

    /** Whether there is copper of [item] about its hole on [layer], or at all where it has no hole. */
    fun hasRing(item: PlacedItem, layer: Layer): Boolean = if (!layer.isCopper) {
        layer in item.layers
    } else {
        when (item) {
            is ViaItem -> connectivity.hasRing(item.key, layer)
            is PadItem -> when (item.item.kind) {
                Pad.Kind.PLATED_HOLE -> connectivity.hasRing(item.key, layer)
                Pad.Kind.HOLE -> layer in item.layers && !item.isAllHole(layer)
                else -> layer in item.layers
            }
            else -> layer in item.layers
        }
    }

    /** What [item] has on [layer]: its copper, or only its hole where it has no ring there. */
    fun shape(item: PlacedItem, layer: Layer): Shape? =
        if (item.hole == null || hasRing(item, layer)) item.shape(layer) else hole(item, layer)

    /** The copper that [item] has on [layer], or its hole where it has no ring there. */
    fun copper(item: PlacedItem, layer: Layer): Shape? = if (item.hole == null || hasRing(item, layer)) item.shape(layer) else item.hole

    /** The hole of [item] as wide as it is on [layer]. */
    fun hole(item: PlacedItem, layer: Layer): ThickSegment? = if (isMachined(item, layer)) item.widestHole else item.hole

    /** The width of the hole of [via], which its net class sets where it has none of its own. */
    fun drill(via: ViaItem): Int {
        if (via.item.drill > 0) return via.item.drill
        val part = if (via.item.kind == Via.Kind.MICRO) NetClass::microviaDrill else NetClass::viaDrill
        return facts.netClass(via.net).source(part)?.let(part) ?: 0
    }

    private companion object {
        /** What items can ask for by themselves. */
        val OWN_KINDS = setOf(ConstraintKind.CLEARANCE, ConstraintKind.HOLE_CLEARANCE)
    }
}

/** Whether the hole leaves no copper of the pad on [layer]. */
internal fun PadItem.isAllHole(layer: Layer): Boolean {
    val shape = item.stack.shape(layer)
    val drill = item.stack.drill ?: return false
    if (shape.offset != Point.ZERO || drill.size.x < shape.size.x) return false
    return if (drill.isSlot) shape.kind == PadShape.Kind.OVAL && drill.size.y >= shape.size.y else shape.kind == PadShape.Kind.CIRCLE
}

/** The copper of a pad or via on all layers; null for anything else. */
internal val PlacedItem.stack: PadStack? get() = when (this) {
    is ViaItem -> item.stack
    is PadItem -> item.stack
    else -> null
}

/** Whether the item is the same on all of its layers, with copper on each. */
internal val PlacedItem.isUniform: Boolean get() =
    stack?.let { it.mode == PadStack.Mode.SAME && it.unusedRings == UnusedRings.KEEP } ?: true

internal val ItemKey.isWhole: Boolean get() = part == ItemKey.Part.WHOLE

/** Whether the item is something that is made on the board, on its own. */
internal val PlacedItem.isDrawn: Boolean get() = when (this) {
    is FootprintItem -> false
    is ZoneItem -> item.rule == null
    is DrawnItem -> isVisible && form !is PictureForm && item !is ReferencePoint
    else -> true
}

/** Whether solder mask covers [via] on the front or the back. */
internal fun CheckScope.isTented(via: ViaItem, isFront: Boolean): Boolean {
    val usual = board.setup.vias
    val stack = via.item.stack
    return if (isFront) stack.front.hasMask ?: usual.hasFrontMask else stack.back.hasMask ?: usual.hasBackMask
}

internal fun CheckScope.isMachined(item: PlacedItem, layer: Layer): Boolean = item.stack?.let { it.clearedWidth(layer, board) > 0 } == true

internal fun CheckScope.netTitle(net: Int): String = if (net == Nets.NONE) "<no net>" else facts.netName(net)

/** Whether any of [item] is on the board. All is, where the board has no edge that closes. */
internal fun CheckScope.isOnBoard(item: PlacedItem): Boolean {
    val outline = outline ?: return true
    if (!item.box.intersects(outline.box)) return false
    val box = Rectangle(item.box.origin, Point(item.box.width.toInt(), item.box.height.toInt()))
    return outline.meets(box) && item.shape(Layer.UNDEFINED)?.let(outline::meets) == true
}

/** The layers on which the copper of [item] is not the same as on one before. */
internal fun CheckScope.unlikeLayers(item: PlacedItem): List<Layer> {
    val stack = item.stack ?: return if (item is ZoneItem) item.layers.toList() else listOfNotNull(item.layers.firstOrNull())
    val layers = item.layers and copper
    return if (stack.mode ==
        PadStack.Mode.SAME
    ) {
        listOfNotNull((layers.takeUnless { it.isEmpty() } ?: item.layers).firstOrNull())
    } else {
        layers.toList()
    }
}
