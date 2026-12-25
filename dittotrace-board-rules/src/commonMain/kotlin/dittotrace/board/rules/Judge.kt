package dittotrace.board.rules

import dittotrace.board.BoardShape
import dittotrace.board.BoardTextBox
import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneJoin
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.BoxTree
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.math.max
import kotlin.math.min

/**
 * Says what the rules of a [book] come to for items of the board. It remembers answers, so each thread needs its own.
 * Only the fills of zones that are [isFilled] count.
 */
class Judge(val book: RuleBook, isFilled: (ZoneItem) -> Boolean = { it.item.isFilled }) {
    private val facts = book.facts
    private val least = book.settings.least
    private val memo = RuleMemo(facts, isFilled)
    private val clauses = arrayOfNulls<Clauses>(ConstraintKind.entries.size * (Layer.COUNT + 1))
    private val byNets = Array(clauses.size) { null as VerdictMap? }
    private val boardLeast = Verdict(ConstraintKind.CLEARANCE, least = least.clearance, source = "board minimum")
    private val classNumbers = HashMap<Int, Int>()

    /**
     * The verdict for [a], or for [a] and [b] together, on [layer], which is [Layer.UNDEFINED] where the question is about no layer.
     * With [isAboutHole] it is for the hole of [a]. What can not be answered goes to [problems].
     */
    fun verdict(
        kind: ConstraintKind,
        a: PlacedItem,
        b: PlacedItem? = null,
        layer: Layer = Layer.UNDEFINED,
        isAboutHole: Boolean = false,
        problems: MutableList<String>? = null,
    ): Verdict {
        ofItems(kind, a, b, layer)?.let { return it }
        val question = RuleQuestion(memo, a, b, layer, kind, isAboutHole, problems)
        val verdict = ofRules(question, kind)
        if (kind == ConstraintKind.PAIR_GAP && b != null) return withClearance(verdict, a, b, layer)
        if (verdict.rule?.isImplicit == false) return verdict
        val pad = if (kind in FOR_PADS) a as? PadItem ?: b as? PadItem else null
        if (pad != null) {
            val parent = pad.parent
            val asParent = if (a === pad) question.with(parent, b) else question.with(a, parent)
            ofRules(asParent, kind).let { if (it.rule?.isImplicit == false) return it }
            ofBoard(kind)?.let { return it }
        }
        return when (kind) {
            ConstraintKind.CLEARANCE -> withLocalClearance(verdict, a, b)
            ConstraintKind.ZONE_CONNECTION, ConstraintKind.THERMAL_GAP, ConstraintKind.SPOKE_WIDTH ->
                ofZone(kind, a as? ZoneItem ?: b as? ZoneItem, pad) ?: verdict
            else -> verdict
        }
    }

    /** How [pad] joins [zone], with pads that only get spokes where they have holes told apart. */
    fun zoneJoin(pad: PlacedItem, zone: ZoneItem, layer: Layer): Verdict {
        val verdict = verdict(ConstraintKind.ZONE_CONNECTION, pad, zone, layer)
        if (verdict.zoneJoin != ZoneJoin.SPOKES_FOR_HOLES) return verdict
        val join = if ((pad.item as? Pad)?.kind == Pad.Kind.PLATED_HOLE) ZoneJoin.SPOKES else ZoneJoin.SOLID
        return Verdict(verdict.kind, verdict.rule, verdict.constraint, source = verdict.source, zoneJoin = join)
    }

    /** The clearance that [item] asks for by itself on [layer]. */
    fun ownClearance(item: PlacedItem, layer: Layer): Int {
        val isHole = (item.item as? Pad)?.kind == Pad.Kind.HOLE
        val verdict = verdict(if (isHole) ConstraintKind.HOLE_CLEARANCE else ConstraintKind.CLEARANCE, item, null, layer)
        return if (verdict.hasLeast) verdict.least else 0
    }

    /** False where no rule of [kind] asks for a distance from [item] that does not follow from what the other thing is. */
    fun leads(kind: ConstraintKind, item: PlacedItem): Boolean {
        val question = RuleQuestion(memo, item, null, Layer.UNDEFINED, kind)
        return clauses(kind, Layer.UNDEFINED).others.any {
            (it.constraint.limits.least ?: 0) > 0 && it.condition?.mayHoldFirst(question) != false
        }
    }

    /** Gives [report] the assertions that do not hold for [item], and the layer each was asked on. */
    fun forEachFailedAssertion(item: PlacedItem, report: (Rule, Constraint, Layer) -> Unit) {
        for (clause in book.clauses(ConstraintKind.ASSERTION)) {
            val layer = assertionLayer(item, clause.rule.layers) ?: continue
            val question = RuleQuestion(memo, item, null, layer, ConstraintKind.ASSERTION)
            if (clause.condition?.holds(question) == false) continue
            if (clause.constraint.assertion?.holds(question) == false) report(clause.rule, clause.constraint, layer)
        }
    }

    private fun assertionLayer(item: PlacedItem, layers: LayerSet): Layer? {
        val common = item.layers and layers
        if (!item.layers.isEmpty() && common.isEmpty()) return null
        val main = item.mainLayer
        return if (!main.isOnBoard || common.isEmpty() || main in layers) main else (common and facts.board.layers.enabled).firstOrNull()
    }

    private fun clauses(kind: ConstraintKind, layer: Layer): Clauses {
        val at = place(kind, layer)
        return clauses[at] ?: book.clauses(kind, layer).also { clauses[at] = it }
    }

    private fun place(kind: ConstraintKind, layer: Layer) = kind.ordinal * (Layer.COUNT + 1) + if (layer.isOnBoard) layer.id + 1 else 0

    private fun ofRules(question: RuleQuestion, kind: ConstraintKind): Verdict {
        val clauses = clauses(kind, question.layer)
        if (!clauses.areAboutNets) return find(clauses, question, kind)
        val a = netKey(question.a)
        val b = netKey(question.b)
        val key = (max(a, b).toLong() shl Int.SIZE_BITS) or min(a, b).toLong()
        val at = place(kind, question.layer)
        val known = byNets[at] ?: VerdictMap().also { byNets[at] = it }
        return known[key] ?: find(clauses, question, kind).also { known[key] = it }
    }

    /** What of an item matters to rules that only ask about nets. */
    private fun netKey(item: PlacedItem?): Int = when {
        item == null -> 0
        else -> {
            val flags = (if (item.isConnected) 1 else 0) + (if (item.isOffCopper) 2 else 0) + (if (item.canHaveNet) 4 else 0)
            ((item.net + 1) shl 3) + flags
        }
    }

    /** Goes through the clauses from the last on, until all that they can say has been said. */
    private fun find(clauses: Clauses, question: RuleQuestion, kind: ConstraintKind): Verdict {
        val a = question.a
        val b = question.b
        if (kind == ConstraintKind.HOLE_TO_HOLE && (a?.hole == null || b?.hole == null)) return Verdict(kind)
        val isOffCopper = kind == ConstraintKind.CLEARANCE && (a?.isOffCopper == true || b?.isOffCopper == true)
        if (isOffCopper) return Verdict(kind)
        val classA = classNumber(a)
        val classB = classNumber(b)
        var last: Clause? = null
        var least: Clause? = null
        var wanted: Clause? = null
        var most: Clause? = null
        var i = clauses.others.size
        while (--i >= 0) {
            val clause = clauses.others[i]
            val limits = clause.constraint.limits
            val isNews = last == null || (least == null && limits.least != null) || (wanted == null && limits.wanted != null) ||
                (most == null && limits.most != null)
            if (!isNews) continue
            if (kind == ConstraintKind.DISALLOW && !clause.isAbout(question)) continue
            if (!clause.holds(question, classA, classB)) continue
            if (last == null) last = clause
            if (least == null && limits.least != null) least = clause
            if (wanted == null && limits.wanted != null) wanted = clause
            if (most == null && limits.most != null) most = clause
            val isDone =
                (least != null || !clauses.setLeast) && (wanted != null || !clauses.setWanted) && (most != null || !clauses.setMost)
            if (isDone) break
        }
        if (last == null && clauses.areaTree != null && a != null) last = keepout(clauses, clauses.areaTree, question, a)
        if (last == null) return Verdict(kind)
        val lowest = least?.constraint?.limits?.least ?: Verdict.NO_LIMIT
        return Verdict(
            kind,
            last.rule,
            last.constraint,
            if (kind in CLEARANCES) min(lowest, WIDEST_CLEARANCE) else lowest,
            wanted?.constraint?.limits?.wanted ?: Verdict.NO_LIMIT,
            most?.constraint?.limits?.most ?: Verdict.NO_LIMIT,
            least?.rule,
            wanted?.rule,
            most?.rule,
            area = last.area,
        )
    }

    private fun keepout(clauses: Clauses, areas: BoxTree, question: RuleQuestion, a: PlacedItem): Clause? {
        var last = -1
        areas.forEach(a.box) { i ->
            val clause = clauses.areas[i]
            val isOwn = a === clause.area?.parent
            if (i > last && !isOwn && clause.isAbout(question) && clause.condition?.holds(question) != false) last = i
        }
        return clauses.areas.getOrNull(last)
    }

    /** Where a clause is for a net class, its condition has to hold with the item of that class first. */
    private fun Clause.holds(question: RuleQuestion, classA: Int, classB: Int): Boolean {
        if (classNumber == RuleBook.NO_CLASS) return condition?.holds(question) != false
        if (condition == null) return classNumber == classA || classNumber == classB
        return (classNumber == classA && condition.holdsInOrder(question)) ||
            (classNumber == classB && condition.holdsInOrder(question.swapped()))
    }

    /** Whether a clause that bans things bans what [question] is about. */
    private fun Clause.isAbout(question: RuleQuestion): Boolean {
        val item = question.a ?: return false
        val what = if (question.isAboutHole) Banned.HOLE else item.banned
        if (what !in constraint.banned) return false
        var layers = item.layers
        if (item is FootprintItem) {
            if (item.form.frontCourtyard.area.polygons.isNotEmpty()) layers = layers or LayerSet.FRONT
            if (item.form.backCourtyard.area.polygons.isNotEmpty()) layers = layers or LayerSet.BACK
        }
        return rule.layers.intersects(layers)
    }

    private fun classNumber(item: PlacedItem?): Int =
        if (item?.isConnected == true) classNumbers.getOrPut(item.net) { book.classNumber(item.net) } else RuleBook.NO_CLASS

    /** What [a] or [b] say themselves, which no rule can change. */
    private fun ofItems(kind: ConstraintKind, a: PlacedItem, b: PlacedItem?, layer: Layer): Verdict? = when (kind) {
        ConstraintKind.CLEARANCE, ConstraintKind.HOLE_CLEARANCE ->
            (if (kind == ConstraintKind.CLEARANCE) ofNetTie(a, b) else null) ?: overriddenClearance(kind, a, b)
        ConstraintKind.ZONE_CONNECTION, ConstraintKind.THERMAL_GAP, ConstraintKind.SPOKE_WIDTH ->
            (a as? PadItem ?: b as? PadItem)?.let { ofPad(kind, it.item.stack.shape(layer), a as? ZoneItem ?: b as? ZoneItem) }
        ConstraintKind.MASK_EXPANSION -> margin(kind, a, b, { it.maskMargin }, { it.overrides.maskMargin }) ?: when (val item = a.item) {
            is BoardShape -> item.maskMargin
            is Track -> item.maskMargin
            else -> null
        }?.let { Verdict(kind, wanted = it, source = "item") }
        ConstraintKind.PASTE_MARGIN -> margin(kind, a, b, { it.pasteMargin }, { it.overrides.pasteMargin })
        ConstraintKind.PASTE_MARGIN_RATIO ->
            margin(kind, a, b, { it.pasteMarginRatio?.inThousandths }, { it.overrides.pasteMarginRatio?.inThousandths })
        else -> null
    }

    private val Double.inThousandths: Int get() = (this * THOUSAND).rounded()

    private inline fun margin(
        kind: ConstraintKind,
        a: PlacedItem,
        b: PlacedItem?,
        ofPad: (Pad) -> Int?,
        ofFootprint: (Footprint) -> Int?,
    ): Verdict? {
        val pad = a as? PadItem ?: b as? PadItem ?: return null
        ofPad(pad.item)?.let { return Verdict(kind, wanted = it, source = PAD) }
        val footprint = pad.parent?.item ?: return null
        return ofFootprint(footprint)?.let { Verdict(kind, wanted = it, source = "footprint ${footprint.reference}") }
    }

    /** Copper that a net tie joins to a pad needs no clearance from the net of that pad. */
    private fun ofNetTie(a: PlacedItem, b: PlacedItem?): Verdict? {
        if (b == null) return null
        val isInOneFootprint = a.parent != null && a.parent === b.parent
        if (!isInOneFootprint && a.isConnected == b.isConnected) return null
        val isTied = (b.isConnected && facts.isTied(a, b.net)) || (a.isConnected && facts.isTied(b, a.net))
        return if (isTied && !a.isOffCopper && !b.isOffCopper) TIED else null
    }

    private fun overriddenClearance(kind: ConstraintKind, a: PlacedItem, b: PlacedItem?): Verdict? {
        val pad = a as? PadItem
        val other = b as? PadItem
        if (pad == null && other == null) return null
        val first = if (pad != null && b?.isOffCopper != true) pad.clearanceOverride else null
        val second = if (other != null && !a.isOffCopper) other.clearanceOverride else null
        val value = max(first ?: 0, second ?: 0)
        if (value == 0) return null
        val lowest = if (kind == ConstraintKind.CLEARANCE) least.clearance else least.holeClearance
        if (value < lowest) return Verdict(kind, least = lowest, source = if (kind == ConstraintKind.CLEARANCE) BOARD else "$BOARD hole")
        val by = checkNotNull(if (value == first) pad else other)
        return Verdict(kind, least = value, source = if (by.item.clearance != null) PAD else "footprint ${by.footprint?.reference}")
    }

    private val PadItem.clearanceOverride: Int? get() = item.clearance ?: footprint?.overrides?.clearance

    private fun ofPad(kind: ConstraintKind, shape: PadShape, zone: ZoneItem?): Verdict? = when (kind) {
        ConstraintKind.ZONE_CONNECTION -> shape.zoneJoin?.let { Verdict(kind, source = PAD, zoneJoin = it) }
        ConstraintKind.THERMAL_GAP -> shape.thermalGap?.takeIf { it > 0 }?.let { Verdict(kind, least = it, source = PAD) }
        else -> shape.spokeWidth?.takeIf { it > 0 }?.let { Verdict(kind, least = max(it, zone?.item?.style?.minWidth ?: 0), source = PAD) }
    }

    private fun ofBoard(kind: ConstraintKind): Verdict? {
        val setup = facts.board.setup
        val value = when (kind) {
            ConstraintKind.MASK_EXPANSION -> setup.maskExpansion
            ConstraintKind.PASTE_MARGIN -> setup.pasteMargin
            ConstraintKind.PASTE_MARGIN_RATIO -> setup.pasteMarginRatio.inThousandths
            else -> return null
        }
        return Verdict(kind, wanted = value, source = "board setup")
    }

    private fun ofZone(kind: ConstraintKind, zone: ZoneItem?, pad: PadItem?): Verdict? {
        if (kind == ConstraintKind.ZONE_CONNECTION) {
            pad?.footprint?.overrides?.zoneJoin?.let { return Verdict(kind, source = "footprint", zoneJoin = it) }
            return zone?.let { Verdict(kind, source = ZONE, zoneJoin = it.item.style.padJoin) }
        }
        val style = zone?.item?.style ?: return null
        return Verdict(kind, least = if (kind == ConstraintKind.THERMAL_GAP) style.thermalGap else style.spokeWidth, source = ZONE)
    }

    private fun withLocalClearance(verdict: Verdict, a: PlacedItem, b: PlacedItem?): Verdict {
        var result = verdict
        var clearance = if (verdict.hasLeast) verdict.least else 0
        for (item in arrayOf(a, b)) {
            val own = when (val it = item?.item) {
                is Pad -> it.clearance
                is Zone -> if (it.rule == null) it.style.clearance else null
                else -> null
            }
            if (own != null && own > clearance) {
                clearance = own
                result = result.withLeast(own, if (item is ZoneItem) ZONE else PAD)
            }
        }
        val isOnCopper = !a.isOffCopper && b?.isOffCopper != true
        return if (isOnCopper && clearance < least.clearance) boardLeast else result
    }

    /** The two nets of a pair have to keep the clearance between them too. */
    private fun withClearance(gap: Verdict, a: PlacedItem, b: PlacedItem, layer: Layer): Verdict {
        val clearance = verdict(ConstraintKind.CLEARANCE, a, b, layer)
        val lowest = if (clearance.hasLeast) clearance.least else 0
        if ((if (gap.hasLeast) gap.least else 0) >= lowest) return gap
        return with(gap) {
            Verdict(kind, rule, constraint, lowest, wanted, most, clearance.leastRule, wantedRule, mostRule, clearance.source)
        }
    }

    private companion object {
        /** Wider clearances would not fit in whole numbers when they are added up. */
        const val WIDEST_CLEARANCE = 500_000_000
        const val THOUSAND = 1000
        const val PAD = "pad"
        const val ZONE = "zone"
        const val BOARD = "board minimum"
        val TIED = Verdict(ConstraintKind.CLEARANCE, least = 0, source = "net tie")
        val CLEARANCES = setOf(
            ConstraintKind.CLEARANCE,
            ConstraintKind.COURTYARD_CLEARANCE,
            ConstraintKind.SILK_CLEARANCE,
            ConstraintKind.HOLE_CLEARANCE,
            ConstraintKind.EDGE_CLEARANCE,
            ConstraintKind.PHYSICAL_CLEARANCE,
            ConstraintKind.PHYSICAL_HOLE_CLEARANCE,
        )
        val FOR_PADS = setOf(
            ConstraintKind.ZONE_CONNECTION,
            ConstraintKind.THERMAL_GAP,
            ConstraintKind.SPOKE_WIDTH,
            ConstraintKind.MASK_EXPANSION,
            ConstraintKind.PASTE_MARGIN,
            ConstraintKind.PASTE_MARGIN_RATIO,
        )
    }
}

/** The layer an item is on first of all. */
private val PlacedItem.mainLayer: Layer get() = when (this) {
    is TrackItem -> item.layer
    is FootprintItem -> item.layer
    else -> layers.firstOrNull() ?: Layer.UNDEFINED
}

/** What a rule has to ban to ban this. */
private val PlacedItem.banned: Banned? get() = when (this) {
    is ViaItem -> when (item.kind) {
        Via.Kind.MICRO -> Banned.MICRO_VIA
        Via.Kind.BLIND -> Banned.BLIND_VIA
        Via.Kind.BURIED -> Banned.BURIED_VIA
        Via.Kind.THROUGH -> Banned.THROUGH_VIA
    }
    is TrackItem -> Banned.TRACK
    is PadItem -> Banned.PAD
    is FootprintItem -> Banned.FOOTPRINT
    is ZoneItem -> if (item.teardrop != null) Banned.TRACK else Banned.ZONE
    else -> when (kind) {
        ItemKind.SHAPE, ItemKind.BARCODE -> Banned.GRAPHIC
        ItemKind.TEXT, ItemKind.TEXT_BOX, ItemKind.TABLE -> Banned.TEXT
        else -> null
    }
}

/** Whether an item is something that nets are made of. Copper drawn in a footprint is not. */
val PlacedItem.isConnected: Boolean get() = when (this) {
    is TrackItem, is ViaItem, is PadItem -> true
    is ZoneItem -> item.rule == null
    else -> canHaveNet && parent == null && layers.intersects(LayerSet.ALL_COPPER)
}

/** Whether rules can ask for the net of an item. */
private val PlacedItem.canHaveNet: Boolean get() = when (this) {
    is TrackItem, is ViaItem, is PadItem, is ZoneItem -> true
    else -> item is BoardShape || item is BoardTextBox
}

/** Whether an item is no copper that others have to keep off. */
val PlacedItem.isOffCopper: Boolean get() = when (this) {
    is TrackItem, is ViaItem -> false
    is PadItem -> !layers.intersects(LayerSet.ALL_COPPER) || (item.kind == Pad.Kind.HOLE && item.isAllHole)
    is ZoneItem -> !layers.intersects(LayerSet.ALL_COPPER) || item.rule?.banned?.isNotEmpty() == true
    else -> !layers.intersects(LayerSet.ALL_COPPER)
}

/** Whether the hole takes away all the copper on some layer. */
private val Pad.isAllHole: Boolean get() {
    val drill = stack.drill?.size ?: Point.ZERO
    return stack.shapes.values.any {
        val isSimple = it.kind == PadShape.Kind.CIRCLE || it.kind == PadShape.Kind.OVAL
        isSimple && it.offset == Point.ZERO && it.size.x <= drill.x && it.size.y <= drill.y
    }
}
