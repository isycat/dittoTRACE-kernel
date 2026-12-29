package dittotrace.routing

import dittotrace.board.BoardShape
import dittotrace.board.Drill
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.PairName
import dittotrace.board.rules.Rule
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.Verdict
import dittotrace.board.rules.hasUserRules
import dittotrace.board.rules.isPositive
import dittotrace.board.rules.isTiedTo
import dittotrace.board.rules.partner
import dittotrace.board.rules.readsPlaces
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.collides
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import kotlin.math.max

/**
 * The rules of a board, as the router asks for them. It remembers answers, so each thread needs its own. If [mindsMask], copper also
 * keeps off what the solder mask leaves open around pads and vias of other nets, which would bridge them.
 */
class BoardRoutingRules(book: RuleBook, internal val mindsMask: Boolean = false) : RoutingRules {
    var book: RuleBook = book
        private set
    private var judge = Judge(book)
    private val facts: BoardFacts get() = book.facts
    val numbers: BoardLayerNumbers = BoardLayerNumbers(book.facts.board.layers.enabled.copper.size)

    private var clearances = PairMemo()
    private var ids = 0
    private val idsOfForms = HashMap<Form, Int>()
    private var readsPlaces = asksWhere(book)

    /** Goes on with [book], which is the same rules for a later state of the board. */
    fun renew(book: RuleBook) {
        this.book = book
        judge = Judge(book)
        clearances = PairMemo()
        readsPlaces = asksWhere(book)
    }

    override val hasPhysicalRules: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        book.hasUserRules(ConstraintKind.PHYSICAL_CLEARANCE) || book.hasUserRules(ConstraintKind.PHYSICAL_HOLE_CLEARANCE)
    }

    override val leniency: Int get() = LENIENCY

    /** What rules can ask about a thing that is not on the board, but for its place. */
    private data class Form(val kind: Int, val net: Int, val layers: LayerRange, val via: Via.Kind?, val isFree: Boolean)

    /** The number of [item], or of its form where no more than that matters; 0 where the answer can not be remembered. */
    private fun idOf(item: RoutedItem): Int {
        if (item.ruleId != 0) return item.ruleId
        val isKnown = item.parent != null
        if (item is Line && (isKnown || readsPlaces)) return 0
        val id = if (isKnown || readsPlaces) ++ids else idsOfForms.getOrPut(formOf(item)) { ++ids }
        if (item !is Line) item.ruleId = id
        return id
    }

    private fun formOf(item: RoutedItem): Form {
        val via = item as? RoutedVia ?: (item as? Hole)?.owner as? RoutedVia
        val kind = if (item.isOf(Kinds.TRACK or Kinds.LINE)) Kinds.SEGMENT else item.kind
        return Form(kind, item.net, item.layers, via?.form?.kind, item.isFreePad)
    }

    override fun clearance(a: RoutedItem, b: RoutedItem, isLenient: Boolean): Int {
        val idA = idOf(a)
        val idB = idOf(b)
        val needed = if (idA == 0 || idB == 0) {
            neededClearance(a, b)
        } else {
            clearances.get((max(idA, idB).toLong() shl Int.SIZE_BITS) or minOf(idA, idB).toLong()) { neededClearance(a, b) }
        }
        return if (isLenient && needed > 0) max(0, needed - LENIENCY) else needed
    }

    /** How far others have to stay off [item] by its own word. */
    fun ownClearance(item: RoutedItem): Int = neededClearance(item, null).let { if (it > 0) max(0, it - LENIENCY) else it }

    private fun neededClearance(a: RoutedItem, b: RoutedItem?): Int {
        val layers = when {
            b == null || b.isEdge -> a.layers
            a.isEdge -> b.layers
            else -> a.layers.intersection(b.layers)
        }.intersection(numbers.all)
        val isExempt = b != null && ((a.net != NoNet.NEVER && a.net == b.net) || a.isFreePad || b.isFreePad)
        var most = 0
        if (!layers.isNone) {
            val kinds = kindsFor(a, b, isExempt)
            for (layer in layers.start..layers.end) for (kind in kinds) most = max(most, least(kind, a, b, layer))
        }
        if (b != null && !isExempt) most = max(most, roomForMasks(a, b, layers))
        return if (isExempt && most == 0) -1 else most
    }

    private fun roomForMasks(a: RoutedItem, b: RoutedItem, layers: LayerRange): Int =
        if (mindsMask && !layers.isNone) max(roomForMask(a, b, layers), roomForMask(b, a, layers)) else 0

    /** How far the copper of [other] has to stay off [item] so that no opening for [item] in the solder mask lays it bare. */
    private fun roomForMask(item: RoutedItem, other: RoutedItem, layers: LayerRange): Int {
        if (!item.isOf(Kinds.SOLID or Kinds.VIA) || other is Hole) return 0
        return SIDES.maxOf { (copper, mask) ->
            val open = if (numbers.number(copper) in layers) onBoard(item, copper) else null
            if (open != null && open.isOpenIn(mask)) growthInMask(open, copper) else 0
        }
    }

    /** Whether [this] leaves the [mask] open where that may not bridge others. */
    internal fun PlacedItem.isOpenIn(mask: Layer): Boolean = mask in layers && (this is PadItem || this is ViaItem || this is DrawnItem) &&
        parent?.item?.attributes?.contains(Footprint.Attribute.ALLOWS_MASK_BRIDGES) != true

    private fun growthInMask(item: PlacedItem, copper: Layer): Int {
        val verdict = judge.verdict(ConstraintKind.MASK_EXPANSION, item, null, copper)
        val growth = when {
            copper !in item.layers -> 0
            verdict.hasWanted -> verdict.wanted
            else -> facts.board.setup.maskExpansion
        }
        return max(0, growth) + book.settings.maskToCopper + book.settings.maxError
    }

    /** What the distance between [a] and [b] is measured by. */
    private fun kindsFor(a: RoutedItem, b: RoutedItem?, isExempt: Boolean): List<ConstraintKind> = buildList {
        holeKind(a, b)?.let(::add)
        if (!isExempt && a.isCopper && b?.isCopper != false) add(ConstraintKind.CLEARANCE)
        if (a.isEdge || b?.isEdge == true) add(ConstraintKind.EDGE_CLEARANCE)
        val isAnyHole = a is Hole || b is Hole
        if (isAnyHole && book.has(ConstraintKind.PHYSICAL_HOLE_CLEARANCE)) add(ConstraintKind.PHYSICAL_HOLE_CLEARANCE)
        if (book.has(ConstraintKind.PHYSICAL_CLEARANCE)) add(ConstraintKind.PHYSICAL_CLEARANCE)
    }

    private fun holeKind(a: RoutedItem, b: RoutedItem?): ConstraintKind? {
        val isSameNet = b != null && a.net != NoNet.NEVER && a.net == b.net
        val isAnyHole = a is Hole || b is Hole
        return when {
            b != null && isDrilled(a) && isDrilled(b) -> ConstraintKind.HOLE_TO_HOLE
            isAnyHole && !isSameNet -> ConstraintKind.HOLE_CLEARANCE
            else -> null
        }
    }

    private fun least(kind: ConstraintKind, a: RoutedItem, b: RoutedItem?, layer: Int): Int {
        val verdict = verdict(kind, a, b, layer) ?: return 0
        return if (verdict.isWaived || !verdict.hasLeast) 0 else verdict.least
    }

    override fun limits(constraint: RoutingConstraint, a: RoutedItem?, b: RoutedItem?, layer: Int): RoutingLimits? {
        if (a == null) return null
        val verdict = verdict(kindOf(constraint), a, b, layer) ?: return null
        if (verdict.isWaived) return RoutingLimits(least = -1, isAllowed = false, rule = verdict.title)
        return RoutingLimits(
            verdict.least.takeIf { verdict.hasLeast },
            verdict.wanted.takeIf { verdict.hasWanted },
            verdict.most.takeIf { verdict.hasMost },
            isTime = verdict.constraint?.isTime == true,
            rule = verdict.title,
        )
    }

    private val Verdict.isWaived: Boolean get() = isIgnored && rule?.origin != Rule.Origin.TUNING_PROFILE

    /**
     * What the rules say of [a] and [b] on [layer], null where that is nothing. Where rules ask for places, each side of a line is
     * asked about by itself, and the least of the answers counts.
     */
    private fun verdict(kind: ConstraintKind, a: RoutedItem, b: RoutedItem?, layer: Int): Verdict? {
        val on = numbers.layer(layer)
        val hasSides = a.hasSides || b?.hasSides == true
        val isSplit = hasSides && readsPlaces && book.readsPlaces(kind)
        if (!isSplit) return judge.verdict(kind, onBoard(a, on), b?.let { onBoard(it, on) }, on).takeIf { !it.isEmpty }
        var best: Verdict? = null
        for ((side, other) in sidesNear(a, b, on)) {
            val verdict = judge.verdict(kind, side, other, on)
            if (!verdict.isEmpty && verdict.isStricterThan(best)) best = verdict
            if (best != null && best.hasLeast && best.least <= 0) break
        }
        return best
    }

    private fun Verdict.isStricterThan(known: Verdict?): Boolean = known == null || (hasLeast && known.hasLeast && least < known.least)

    /** Each side of [a] with each of [b], but of two lines only those that are near each other. */
    private fun sidesNear(a: RoutedItem, b: RoutedItem?, on: Layer): Sequence<Pair<PlacedItem, PlacedItem?>> {
        val areTracks = a is Line && b is Line && a.hasSides && b.hasSides
        val near = if (areTracks) 2 * max(a.width, b.width) else null
        val others = b?.let { sidesOf(it, on) } ?: listOf(null)
        return sidesOf(a, on).asSequence().flatMap { side ->
            val reach = near?.let { side.box.inflated(it) }
            others.asSequence().filter { reach == null || it == null || reach.intersects(it.box) }.map { side to it }
        }
    }

    private val RoutedItem.hasSides: Boolean get() = this is Line && parent == null && segmentCount > 1

    private fun sidesOf(item: RoutedItem, layer: Layer): List<PlacedItem> = if (item is Line && item.hasSides) {
        (0 until item.segmentCount).map { trackOf(item, item.path.segment(it), item.width, layer) }
    } else {
        listOf(onBoard(item, layer))
    }

    /** What [item] is on the board, or a stand-in that is as [item] would be there. */
    private fun onBoard(item: RoutedItem, layer: Layer): PlacedItem {
        item.parent?.let { return it }
        val via = item as? RoutedVia ?: (item as? Hole)?.owner as? RoutedVia
        if (via != null || item is Hole) return via?.standIn ?: viaOf(item, via).also { via?.standIn = it }
        val width = if (item is Line) item.width else (item as? LinkedItem)?.width ?: 0
        return trackOf(item, Segment(item.anchor(0), item.anchor(maxOf(0, item.anchorCount - 1))), width, layer)
    }

    private fun trackOf(item: RoutedItem, at: Segment, width: Int, layer: Layer): PlacedItem =
        TrackItem(NOWHERE, TrackSegment(NO_ID, at.a, at.b, width, layer, boardNet(item.net)))

    private fun viaOf(item: RoutedItem, via: RoutedVia?): PlacedItem {
        val layers = via?.layers ?: numbers.all
        val size = via?.form?.diameters?.first() ?: 0
        val drill = via?.drill ?: 0
        val stack = PadStack(PadShape(size = Point(size, size)), Drill(Point(drill, drill)))
        val at = via?.at ?: checkNotNull(item.shape(-1)).center
        val kind = via?.form?.kind ?: Via.Kind.THROUGH
        return ViaItem(
            NOWHERE,
            Via(NO_ID, at, stack, kind, numbers.layer(layers.start), numbers.layer(layers.end), boardNet(item.net)),
        )
    }

    override fun coupledNet(net: Int): Int? = if (net > 0) facts.partner(net) else null

    override fun polarity(net: Int): Int = PairName.of(netName(net)).let {
        when (it?.isPositive) {
            null -> 0
            true -> 1
            false -> -1
        }
    }

    override fun pairOf(item: RoutedItem): NetPair? {
        val partner = coupledNet(item.net) ?: return null
        return if (facts.isPositive(item.net)) NetPair(item.net, partner) else NetPair(partner, item.net)
    }

    override fun netName(net: Int): String = if (net > 0) facts.netName(net) else ""

    override fun isInNetTie(item: RoutedItem): Boolean = item.parent?.footprint?.isNetTie == true

    override fun isAllowedByNetTie(item: RoutedItem, place: Point, other: RoutedItem): Boolean {
        val tied = other.parent ?: return false
        val footprint = tied.parent?.takeIf { it.item.isNetTie } ?: return false
        if (item.parent?.parent === footprint) return true
        return item.net >= 0 && tied.isTiedTo(item.net, numbers.layer(item.layers.start), place, LENIENCY)
    }

    override fun isDrilled(item: RoutedItem): Boolean {
        if (item !is Hole) return false
        val parent = item.parent ?: return (item.owner as? RoutedVia)?.let { it.form.kind != Via.Kind.MICRO } ?: false
        return when (val on = parent.item) {
            is Via -> on.kind != Via.Kind.MICRO
            is Pad -> on.stack.drill?.size.let { it != null && it.x == it.y }
            else -> false
        }
    }

    override fun keepout(area: RoutedItem, item: RoutedItem): Keepout {
        val rule = (area.parent as? ZoneItem)?.item?.rule ?: return Keepout.NONE
        if (!rule.forbidsAnything) return Keepout.NONE
        val isForbidden = when {
            item.isOf(Kinds.TRACK or Kinds.LINE) -> rule.forbidsTracks
            item.isOf(Kinds.VIA or Kinds.HOLE) -> rule.forbidsVias
            else -> false
        }
        return if (isForbidden) Keepout.FORBIDS else Keepout.ALLOWS
    }

    override fun hasCopper(item: RoutedItem, layers: LayerRange): Boolean {
        val shared = item.layers.intersection(layers)
        if (shared.isNone) return false
        val parent = item.parent
        val isOptional = (parent is ViaItem || parent is PadItem) && item !is Hole
        return when {
            isOptional -> (shared.start..shared.end).any { hasRing(parent, numbers.layer(it)) }
            item is RoutedVia -> (shared.start..shared.end).any(item::joins)
            else -> true
        }
    }

    private fun hasRing(item: PlacedItem, layer: Layer): Boolean {
        val stack = (item.item as? Via)?.stack ?: (item.item as? Pad)?.stack
        return if (stack?.isRingOptional(layer) == true) facts.connectivity.value.hasRing(item.key, layer) else layer in item.layers
    }

    override fun touchesZone(item: RoutedItem): Boolean {
        if (item.net == NoNet.NEVER) return true
        val layer = numbers.layer(item.layers.start)
        val shape = item.shape(item.layers.start)
        if (layer == Layer.UNDEFINED || shape == null) return true
        return facts.zones.any {
            it.item.rule == null && it.item.teardrop == null && it.net == item.net && layer in it.layers &&
                it.box.intersects(shape.box) && it.outline.collides(shape, 0, null)
        }
    }

    override fun withoutJoined(joined: List<RoutedItem>, others: List<RoutedItem>): List<RoutedItem> {
        val connectivity = facts.connectivity.value
        val reached = HashSet<ItemKey>()
        for (parent in joined.mapNotNullTo(LinkedHashSet()) { it.parent }) {
            reached += parent.key
            reached += connectivity.joinedTo(parent.key)
        }
        return others.filter { it.parent == null || it.parent?.key !in reached }
    }

    override fun boardLayer(layer: Int): Layer = numbers.layer(layer)

    companion object {
        /** By how much distances may fall short, in nanometres. */
        const val LENIENCY: Int = 500

        /** The copper layers that the solder mask is on, each with the layer of its mask. */
        internal val SIDES = listOf(Layer.FRONT_COPPER to Layer.FRONT_MASK, Layer.BACK_COPPER to Layer.BACK_MASK)
        private val NOWHERE = ItemKey(-1)
        private val NO_ID = Uuid(0, 0)

        private fun boardNet(net: Int) = if (net > 0) net else Nets.NONE

        /** Whether the distance between things can depend on where they are. */
        private fun asksWhere(book: RuleBook) = listOf(
            ConstraintKind.CLEARANCE,
            ConstraintKind.HOLE_CLEARANCE,
            ConstraintKind.HOLE_TO_HOLE,
            ConstraintKind.EDGE_CLEARANCE,
            ConstraintKind.PHYSICAL_CLEARANCE,
            ConstraintKind.PHYSICAL_HOLE_CLEARANCE,
        ).any(book::readsPlaces)

        private fun kindOf(constraint: RoutingConstraint): ConstraintKind = when (constraint) {
            RoutingConstraint.CLEARANCE -> ConstraintKind.CLEARANCE
            RoutingConstraint.PAIR_GAP -> ConstraintKind.PAIR_GAP
            RoutingConstraint.LENGTH -> ConstraintKind.LENGTH
            RoutingConstraint.WIDTH -> ConstraintKind.TRACK_WIDTH
            RoutingConstraint.VIA_DIAMETER -> ConstraintKind.VIA_DIAMETER
            RoutingConstraint.VIA_HOLE -> ConstraintKind.HOLE_SIZE
            RoutingConstraint.HOLE_CLEARANCE -> ConstraintKind.HOLE_CLEARANCE
            RoutingConstraint.EDGE_CLEARANCE -> ConstraintKind.EDGE_CLEARANCE
            RoutingConstraint.HOLE_TO_HOLE -> ConstraintKind.HOLE_TO_HOLE
            RoutingConstraint.PAIR_SKEW -> ConstraintKind.SKEW
            RoutingConstraint.MOST_UNCOUPLED -> ConstraintKind.PAIR_UNCOUPLED
            RoutingConstraint.PHYSICAL_CLEARANCE -> ConstraintKind.PHYSICAL_CLEARANCE
            RoutingConstraint.PHYSICAL_HOLE_CLEARANCE -> ConstraintKind.PHYSICAL_HOLE_CLEARANCE
        }
    }
}

/** Whether [this] is drawn on the edge of the board or its margin. */
internal val RoutedItem.isEdge: Boolean get() = (parent?.item as? BoardShape)?.layer.let { it == Layer.EDGE_CUTS || it == Layer.MARGIN }

private val RoutedItem.isCopper: Boolean get() = this is Hole || parent?.layers?.intersects(LayerSet.ALL_COPPER) != false
