package dittotrace.board.checks

import dittotrace.board.ItemKey
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.connectivity.LooseIslands
import dittotrace.board.connectivity.looseIslands
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.Rule
import dittotrace.board.rules.Verdict
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Contact
import dittotrace.geometry.NearestPair
import dittotrace.geometry.Point
import dittotrace.geometry.Shape
import dittotrace.geometry.nearestPoints
import dittotrace.model.Layer
import dittotrace.model.Severity
import dittotrace.model.Uuid
import kotlin.math.max

/** A violation, by which check it was found, and the handles of the items, the net, or the piece of copper that it depends on. */
internal class Found(
    val check: Int,
    val first: Int,
    val second: Int,
    val net: Int,
    val violation: Violation,
    private val copper: PieceAt?,
) {
    val layer: Layer get() = copper?.layer ?: Layer.UNDEFINED
    val piece: ItemKey? get() = copper?.key
}

/** Names a piece of copper. */
internal class PieceAt(val key: ItemKey, val layer: Layer)

/** What one thread uses to check: a judge and a place for what is found. [redone] holds the handles that are being checked. */
internal class Desk(val scope: CheckScope, private val redone: Set<Int>?) {
    val judge = Judge(scope.book)
    val openings = MaskOpenings(scope, judge)
    val contact = Contact()
    val connectivity: Connectivity get() = scope.connectivity
    val found = ArrayList<Found>()
    private val islands = HashMap<Int, Map<Layer, LooseIslands>>()
    private var check = 0
    private var item: PlacedItem? = null
    private var net = NO_NET
    private var piece: CopperPiece? = null

    fun start(check: Int, item: PlacedItem? = null, net: Int = NO_NET, piece: CopperPiece? = null) {
        this.check = check
        this.item = item
        this.net = net
        this.piece = piece
    }

    /** Whether the pair of the item that is being checked and [other] is to be looked at now, and not when it is the turn of [other]. */
    fun isMine(other: PlacedItem): Boolean {
        val item = checkNotNull(item)
        if (redone != null && other.key.handle !in redone) return true
        // Zones have many others near them, which can share the work.
        if ((item is ZoneItem) != (other is ZoneItem)) return other is ZoneItem
        return item.key < other.key
    }

    /** Whether [item] is not looked at again, though something else is. */
    fun isKept(item: PlacedItem): Boolean = redone != null && item.key.handle !in redone

    /** Whether only what was changed is looked at. */
    val isPartial: Boolean get() = redone != null

    fun verdict(kind: ConstraintKind, a: PlacedItem, b: PlacedItem? = null, layer: Layer = Layer.UNDEFINED): Verdict =
        judge.verdict(kind, a, b, layer)

    /** What the fills of the zone under [handle] have that joins nothing. */
    fun looseIslands(handle: Int): Map<Layer, LooseIslands> = islands.getOrPut(handle) { connectivity.looseIslands(handle) }

    /** Whether what [check] finds is of any interest. */
    fun wants(check: BoardCheck): Boolean = scope.settings.severity(check) != Severity.IGNORED

    fun report(
        check: BoardCheck,
        items: List<PlacedItem>,
        place: Place,
        layer: Layer = Layer.UNDEFINED,
        detail: String = "",
        rule: Rule? = null,
        message: String = if (detail.isEmpty()) check.title else "${check.title} ($detail)",
        ids: List<Uuid> = items.map { it.item.id },
        keys: List<ItemKey> = items.map { it.key },
        unequal: Violation.Unequal? = null,
    ) {
        if (!wants(check)) return
        val severity = rule?.severity ?: scope.settings.severity(check)
        if (severity == Severity.IGNORED) return
        val violation = Violation(check, severity, message, keys, ids, place.at, layer, rule, place.span, unequal = unequal)
        val own = item?.key?.handle ?: NONE
        val other = items.map { it.key.handle }.find { it != own } ?: own
        found += Found(this.check, own, other, net, violation, piece?.let { PieceAt(it.key, it.layer) })
    }

    /** Where [a] and [b] are to each other, which touch at [at] where their [distance] is 0. */
    fun between(a: Shape, b: Shape, distance: Int, at: Point): Place {
        if (distance == 0) return Place(at, Violation.Span(at, at))
        val pair: NearestPair = a.nearestPoints(b) ?: return Place(at)
        return Place(at, Violation.Span(pair.first, pair.second))
    }

    companion object {
        const val NO_NET = -1
        const val NONE = -1

        /** How much nearer than allowed things may be before it counts. */
        const val EPSILON = 500
    }
}

/** The least that is asked for, which is nothing where no rule says. */
internal val Verdict.floor: Int get() = if (hasLeast) least else 0

/** Whether anything is asked for. */
internal val Verdict.asksForRoom: Boolean get() = !isIgnored && floor > 0

/** How near things can be before it counts. */
internal val Verdict.reach: Int get() = max(0, floor - Desk.EPSILON)

/** What a report says of a [limit] that [actual] does not keep. */
internal fun Verdict.broken(what: String, limit: Int, actual: Int, rule: Rule? = this.rule): String {
    val (shownLimit, shownActual) = measures(limit, actual)
    return "${title(rule)} $what $shownLimit; actual $shownActual"
}

/** As [broken], but a least that no rule of the user sets is said to be of the board. */
internal fun Verdict.belowLeast(what: String, actual: Int): String {
    val (shownLimit, shownActual) = measures(least, actual)
    val name = if (leastRule?.isImplicit == true) "board setup constraints" else title
    return "$name $what $shownLimit; actual $shownActual"
}
