package dittotrace.board.checks

import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.isConnected
import dittotrace.board.tieGroups
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.addTo
import dittotrace.geometry.AreaIndex
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.collides
import dittotrace.geometry.deflate
import dittotrace.geometry.nearestPoints
import dittotrace.geometry.simplify
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.math.max

/** A side of a board: its copper, its solder mask and its silkscreen. */
internal enum class MaskSide(val copper: Layer, val mask: Layer, val silk: Layer) {
    FRONT(Layer.FRONT_COPPER, Layer.FRONT_MASK, Layer.FRONT_SILK),
    BACK(Layer.BACK_COPPER, Layer.BACK_MASK, Layer.BACK_SILK),
}

/** Whether silkscreen keeps off the solder mask as it will be made, where strips narrower than the least are left out. */
internal object SilkOnMaskCheck : WatchfulCheck() {
    override val finds = listOf(BoardCheck.SILK_OVER_MASK)
    override val kinds = listOf(ConstraintKind.SILK_CLEARANCE, ConstraintKind.MASK_EXPANSION)

    override fun isNeeded(scope: CheckScope): Boolean = scope.board.setup.minMaskWidth > 0

    override fun watches(item: PlacedItem): Boolean = item.isDrawn && MaskSide.entries.any { it.silk in item.layers }

    override fun layersTouched(item: PlacedItem, scope: CheckScope): LayerSet =
        LayerSet.of(MaskSide.entries.filter { it.mask in item.layers }.map { it.silk })

    override fun reach(scope: CheckScope): Int =
        max(0, scope.reach(ConstraintKind.SILK_CLEARANCE)) + scope.widestOpening + 2 * scope.board.setup.minMaskWidth

    override fun check(item: PlacedItem, desk: Desk) {
        if (!item.isDrawn || !item.layers.intersects(desk.scope.silk)) return
        for (side in MaskSide.entries) if (side.silk in item.layers && side.silk in desk.scope.silk) check(item, side, desk)
    }

    private fun check(item: PlacedItem, side: MaskSide, desk: Desk) {
        val verdict = desk.verdict(ConstraintKind.SILK_CLEARANCE, item, null, side.mask)
        val least = verdict.floor
        if (verdict.isIgnored || least < 0) return
        val shape = item.shape(side.silk) ?: return
        val openings = openings(item, shape, least, side, desk) ?: return
        val contact = desk.contact
        if (!AreaIndex(openings).collides(shape, least, contact)) return
        val detail = if (least > 0) verdict.broken("clearance", least, contact.distance) else ""
        desk.report(BoardCheck.SILK_OVER_MASK, listOf(item), Place(contact.at), side.silk, detail, verdict.rule)
    }

    /** What the mask leaves open near [shape], or null where that is too far off to matter. */
    private fun openings(item: PlacedItem, shape: Shape, least: Int, side: MaskSide, desk: Desk): PolygonSet? {
        val scope = desk.scope
        val width = scope.board.setup.minMaskWidth
        val near = ArrayList<PlacedItem>()
        var isNear = false
        scope.view.forEach(side.mask, item.box.inflated(reach(scope))) { other ->
            if (other.isDrawn) {
                near += other
                isNear = isNear || desk.openings.shape(other, side.mask)?.collides(shape, least + width) == true
            }
        }
        if (!isNear) return null
        val open = PolygonSet()
        for (other in near) {
            val growth = if (other is ZoneItem) 0 else desk.openings.growth(other, side.mask) + width / 2
            other.addTo(open, side.mask, growth, scope.settings.maxError, ErrorSide.OUTSIDE)
        }
        open.simplify()
        open.deflate(width / 2, CornerStyle.CHAMFERED, scope.settings.maxError)
        return open
    }
}

/** Whether openings in the solder mask lay bare copper of different nets. */
internal object MaskBridgeCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.MASK_BRIDGE)
    override val kinds = listOf(ConstraintKind.BRIDGED_MASK, ConstraintKind.MASK_EXPANSION)

    override fun reach(scope: CheckScope): Int = 2 * scope.widestOpening + max(scope.board.setup.minMaskWidth, scope.settings.maskToCopper)

    override fun check(item: PlacedItem, desk: Desk) {
        if (!item.isDrawn) return
        val near = item.box.inflated(reach(desk.scope))
        for (side in MaskSide.entries) {
            val seen = HashSet<ItemKey>()
            for (layer in listOf(side.mask, side.copper)) {
                if (side.mask !in item.layers && (layer == side.copper || side.copper !in item.layers)) continue
                desk.scope.view.forEach(layer, near) { other ->
                    if (other.isDrawn && desk.isMine(other) && seen.add(other.key)) MaskPair(desk, side, item, other).check()
                }
            }
        }
    }
}

/** Whether an opening in the solder mask that belongs to no copper lays bare copper of different nets. */
internal object MaskApertureCheck : WatchfulCheck() {
    override val finds = listOf(BoardCheck.MASK_BRIDGE)
    override val kinds = listOf(ConstraintKind.BRIDGED_MASK, ConstraintKind.MASK_EXPANSION)

    override fun watches(item: PlacedItem): Boolean = item is PadItem || MaskSide.entries.any { it.mask in item.layers }

    override fun layersTouched(item: PlacedItem, scope: CheckScope): LayerSet =
        LayerSet.of(MaskSide.entries.filter { it.mask in item.layers || it.copper in item.layers }.flatMap { listOf(it.mask, it.copper) })

    override fun reach(scope: CheckScope): Int = MaskBridgeCheck.reach(scope)

    private class Bared(val item: PlacedItem, val at: Point)

    override fun check(item: PlacedItem, desk: Desk) {
        if (!item.isDrawn || !item.isAperture(desk.scope) || item.parent?.item?.allowsMaskBridges == true) return
        for (side in MaskSide.entries) check(item, side, desk)
    }

    private fun check(aperture: PlacedItem, side: MaskSide, desk: Desk) {
        if (side.mask !in aperture.layers && side.copper !in aperture.layers) return
        val bared = ArrayList<Bared>()
        desk.scope.view.forEach(side.copper, aperture.box.inflated(reach(desk.scope))) { other ->
            if (other.isDrawn && other.isConnected && other.net > Nets.NONE && other.key != aperture.key) {
                MaskPair(desk, side, aperture, other).baredByFirst()?.let { bared += Bared(other, it) }
            }
        }
        if (bared.size < 2) return
        bared.sortWith(compareBy({ it.item.item.id }, { it.item.key }))
        val first = bared.first().item
        val reported = HashSet<Set<ItemKey>>()
        for (one in bared.map { it.item }) {
            if (one.net == first.net || isOfTie(aperture, first, one)) continue
            for (two in bared.map { it.item }) {
                if (two.net == one.net || isOfTie(aperture, two, one)) continue
                if (reported.add(setOf(one.key, two.key))) desk.reportBridge(side, two, one, side.mask, aperture)
            }
        }
    }

    /** Whether the parts [a] and [b] of the footprint of the [aperture] may be bridged. */
    private fun isOfTie(aperture: PlacedItem, a: PlacedItem, b: PlacedItem): Boolean = when {
        aperture.parent == null || b.parent !== aperture.parent -> false
        a is PadItem && b is PadItem -> a.isSamePadAs(b) || a.isTiedTo(b)
        a is PadItem -> b.item is BoardShape && aperture.hasPad(a.item.number)
        b is PadItem -> a.item is BoardShape && aperture.hasPad(b.item.number)
        else -> false
    }

    private fun PlacedItem.hasPad(number: String): Boolean = parent?.pads?.any { it.item.number == number } == true
}

/** Two items at an opening of the solder mask on a [side], in either of which it can be. */
private class MaskPair(private val desk: Desk, private val side: MaskSide, private val a: PlacedItem, private val b: PlacedItem) {
    private val scope = desk.scope

    fun check() {
        if (itemsTouch() != null && !a.isAperture(scope) && !b.isAperture(scope) && a.canBridge(b) && b.canBridge(a)) {
            desk.reportBridge(side, a, b, side.mask)
        }
        val zone = a as? ZoneItem ?: b as? ZoneItem ?: return
        val other = if (zone === a) b else a
        if (!other.isAperture(scope) && copperTouches(other, zone) != null) desk.reportBridge(side, other, zone, side.copper)
    }

    /** Where the opening of the first item lays bare the second; null where it does not, or where that is the opening. */
    fun baredByFirst(): Point? {
        val isOpening = !b.isAperture(scope) || a.key < b.key
        return (if (isOpening) itemsTouch() else null) ?: (b as? ZoneItem)?.let { copperTouches(a, it) }
    }

    /** Where the opening of one is too near to the other's, or to its copper where it has none. */
    private fun itemsTouch(): Point? {
        if ((a is ZoneItem && b is ZoneItem) || isFine()) return null
        val isOpenA = a.isOpen
        val isOpenB = b.isOpen
        if (!isOpenA && !isOpenB) return null
        val shapeA = (if (isOpenA) desk.openings.shape(a, side.mask) else a.bareCopper) ?: return null
        val shapeB = (if (isOpenB) desk.openings.shape(b, side.mask) else b.bareCopper) ?: return null
        val least = if (isOpenA && isOpenB) scope.board.setup.minMaskWidth else scope.settings.maskToCopper
        if (!shapeA.collides(shapeB, least, desk.contact)) return null
        val at = desk.contact.at
        val mayA = a.mayBridge(isOpenA)
        val mayB = b.mayBridge(isOpenB)
        return at.takeUnless { (a.isAperture(scope) && mayA) || (b.isAperture(scope) && mayB) || (mayA && mayB) }
    }

    /** Where the opening of [item] is too near to the copper of [zone]. */
    private fun copperTouches(item: PlacedItem, zone: ZoneItem): Point? {
        if (item is ZoneItem || !item.isOpen || side.copper !in zone.layers) return null
        if (item.isConnected && item.net == zone.net && zone.net > Nets.NONE) return null
        val fill = scope.fill(zone, side.copper) ?: return null
        val shape = desk.openings.shape(item, side.mask) ?: return null
        return if (fill.collides(shape, scope.settings.maskToCopper, desk.contact)) desk.contact.at else null
    }

    /** Whether the two can be bridged without harm. */
    private fun isFine(): Boolean {
        if (a.isConnected && b.isConnected && a.net > Nets.NONE && a.net == b.net) return true
        val footprint = a.parent
        if (footprint != null && footprint === b.parent) {
            if (scope.board.setup.allowsMaskBridges || footprint.item.allowsMaskBridges) return true
        }
        if (a is PadItem && b is PadItem && (a.isSamePadAs(b) || a.isTiedTo(b))) return true
        return a.isTiedToNetOf(b) || b.isTiedToNetOf(a)
    }

    private fun PlacedItem.isTiedToNetOf(other: PlacedItem): Boolean =
        parent?.item?.isNetTie == true && (!other.isConnected || scope.facts.isTied(this, other.net))

    private val PlacedItem.isOpen: Boolean get() = side.mask in layers && !(this is PadItem && isBareHole)

    private val PlacedItem.bareCopper: Shape? get() = if (side.copper in layers &&
        this !is ZoneItem
    ) {
        scope.shape(this, side.copper)
    } else {
        null
    }

    private fun PlacedItem.mayBridge(isOpen: Boolean): Boolean =
        desk.verdict(ConstraintKind.BRIDGED_MASK, this, null, if (isOpen) side.mask else side.copper).isIgnored

    /** Whether it matters that this is bridged to [other]. */
    private fun PlacedItem.canBridge(other: PlacedItem): Boolean {
        val footprint = parent ?: return true
        if (footprint.item.allowsMaskBridges) return false
        if (this !is PadItem || !footprint.item.isNetTie) return true
        val groups = footprint.item.tieGroups()
        val group = groups[item.number] ?: return true
        return other.isConnected && footprint.pads.none { it.net == other.net && groups[it.item.number] == group }
    }
}

private fun Desk.reportBridge(side: MaskSide, one: PlacedItem, two: PlacedItem, layer: Layer, aperture: PlacedItem? = null) {
    val isInOrder = one.item.id <= two.item.id
    val first = if (isInOrder) one else two
    val second = if (isInOrder) two else one
    val gap = second.shape(side.copper)?.let { first.shape(side.copper)?.nearestPoints(it) }
    val at = gap?.let { Segment(it.first, it.second).center } ?: first.place
    val message = "${if (side == MaskSide.FRONT) "Front" else "Rear"} solder mask aperture bridges items with different nets"
    report(BoardCheck.MASK_BRIDGE, listOfNotNull(aperture, first, second), Place(at), layer, message = message)
}

private val Footprint.allowsMaskBridges: Boolean get() = Footprint.Attribute.ALLOWS_MASK_BRIDGES in attributes

/** Whether it opens the mask for no copper of its own. */
private fun PlacedItem.isAperture(scope: CheckScope): Boolean = when {
    this is PadItem && isFree(scope.facts) -> true
    else -> MaskSide.entries.any { it.mask in layers } && layers.copper.isEmpty()
}

private fun PadItem.isSamePadAs(other: PadItem): Boolean =
    parent === other.parent && item.number.isNotEmpty() && item.number == other.item.number

private fun PadItem.isTiedTo(other: PadItem): Boolean {
    val footprint = parent?.item ?: return false
    if (other.parent !== parent || !footprint.isNetTie) return false
    val groups = footprint.tieGroups()
    return groups[item.number].let { it != null && it == groups[other.item.number] }
}

/** Whether the pad is a hole without a ring. */
private val PadItem.isBareHole: Boolean get() = item.kind == Pad.Kind.HOLE && item.stack.shapes.keys.all(::isAllHole)
