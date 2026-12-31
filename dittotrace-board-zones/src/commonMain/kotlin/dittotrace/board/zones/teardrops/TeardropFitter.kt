package dittotrace.board.zones.teardrops

import dittotrace.board.BoardPicture
import dittotrace.board.ReferencePoint
import dittotrace.board.TeardropStyle
import dittotrace.board.Track
import dittotrace.board.Zone
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.shape
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.board.zones.ZoneRings
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Shape
import dittotrace.geometry.collides
import dittotrace.geometry.simplify
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.math.max
import kotlin.math.min

/** How much closer than its clearance copper may be, for what rounding does. */
private const val TOLERANCE = 500

/** How often the widest teardrop with space is looked for between two widths. */
private const val WIDTH_STEPS = 4

/** The place for a teardrop [id] on [track], which is [source] or a piece of it, to what is about [at]. */
internal class TeardropPlace(
    val id: Uuid,
    val kind: Zone.Teardrop,
    val track: Track,
    val source: TrackItem,
    val target: PlacedItem,
    val at: Point,
) {
    val layer: Layer get() = track.layer

    /** Whether this teardrop is made before [zone] is: those at pads and vias come first, and then it goes by the ids. */
    fun isBefore(zone: Zone): Boolean = compareValues(zone.teardrop, kind).let { if (it != 0) it else zone.id.compareTo(id) } > 0
}

/** An outline that keeps off all copper that was asked about, and all the [areas] on the way to it that do. */
internal class FittedOutline(val outline: Polyline, val areas: List<PolygonSet>)

/** Copper by layer that came after the view of the board was made. */
internal interface AddedCopper {
    /** Calls [action] with what is on [layer] and near [box]. */
    fun forEach(layer: Layer, box: Box, action: (PlacedItem) -> Unit)

    object None : AddedCopper {
        override fun forEach(layer: Layer, box: Box, action: (PlacedItem) -> Unit) = Unit
    }
}

/**
 * Fits teardrops between the copper of the board of [book], in which the teardrops that are [gone], and those made later, do not
 * count. Each thread needs its own. [reach] is the widest clearance there is.
 */
internal class TeardropFitter(
    private val book: RuleBook,
    private val rings: ZoneRings,
    private val reach: Int,
    private val gone: Set<ZoneItem>,
) {
    private val view = book.facts.view
    private val maxError = book.settings.maxError
    private val outlines = TeardropOutlines(view, maxError)
    private val judge = Judge(book)

    fun end(item: PlacedItem, at: Point, layer: Layer): TeardropEnd = TeardropEnd(item, at, layer, maxError)

    /** The outline of the widest teardrop at [place] that keeps off copper of other nets, of the board and of what was [added]. */
    fun fit(style: TeardropStyle, place: TeardropPlace, added: AddedCopper = AddedCopper.None): FittedOutline? {
        val target = end(place.target, place.at, place.layer)
        val surroundings = Surroundings(place, added)
        val areas = ArrayList<PolygonSet>()
        fun checked(outline: Polyline?): Polyline? {
            val area = PolygonSet((outline ?: return null).copy()).also { it.simplify() }
            if (surroundings.touches(area)) return null
            areas += area
            return outline
        }

        fun tried(widest: Int) = checked(outlines.outline(style.copy(widest = widest), place.track, place.source, target))
        val whole = outlines.outline(style, place.track, place.source, target) ?: return null
        val best = checked(whole) ?: widest(place.track.width, target.widest(style), ::tried)
        return best?.let { FittedOutline(it, areas) }
    }

    /** The widest outline that [tried] gives for a width from [least] on and below [most]. */
    private fun widest(least: Int, most: Int, tried: (Int) -> Polyline?): Polyline? {
        var best = (if (least < most) tried(least) else null) ?: return null
        var width = least
        var tooWide = most
        repeat(WIDTH_STEPS) {
            if (tooWide - width <= 1) return best
            val middle = width + (tooWide - width) / 2
            val outline = tried(middle)
            if (outline == null) {
                tooWide = middle
            } else {
                width = middle
                best = outline
            }
        }
        return best
    }

    private fun TeardropEnd.widest(style: TeardropStyle): Int =
        (width * style.widthRatio).rounded().let { if (style.widest > 0) min(style.widest, it) else it }

    /** Whether one of [areas], teardrops at [place], comes too near to copper that was [added]. */
    fun touches(place: TeardropPlace, areas: List<PolygonSet>, added: AddedCopper): Boolean =
        Surroundings(place, added).let { near -> areas.any(near::touchesAdded) }

    /** The copper about the teardrop at [place]. */
    private inner class Surroundings(private val place: TeardropPlace, private val added: AddedCopper) {
        private val layer = place.layer
        private val net = place.source.net
        private val clearances = HashMap<PlacedItem, Int>()
        private val joined = HashMap<PlacedItem, Boolean>()
        private val ends: List<Shape> by lazy(LazyThreadSafetyMode.NONE) {
            shapes(place.target) + shapes(place.source) + place.track.shape()
        }

        fun touches(area: PolygonSet): Boolean = touches(area) { box, action -> view.forEach(layer, box, action) } || touchesAdded(area)

        fun touchesAdded(area: PolygonSet): Boolean = touches(area) { box, action -> added.forEach(layer, box, action) }

        private inline fun touches(area: PolygonSet, forEachNear: (Box, (PlacedItem) -> Unit) -> Unit): Boolean {
            if (area.isEmpty()) return false
            var isTouched = false
            forEachNear(area.box.inflated(reach)) { item ->
                if (!isTouched && item.isCopper() && !isOwn(item)) {
                    isTouched = shapes(item).any { area.collides(it, clearance(item)) }
                }
            }
            return isTouched
        }

        private fun PlacedItem.isCopper(): Boolean = when (this) {
            is ZoneItem -> isTeardrop && (key.handle < 0 || !(this in gone || parent != null || place.isBefore(item)))
            is DrawnItem -> isVisible && item !is BoardPicture && item !is ReferencePoint
            else -> true
        }

        /** Whether [item] is what the teardrop joins, or of the same net. Without a net, what touches the ends counts as that. */
        private fun isOwn(item: PlacedItem): Boolean = when {
            item === place.target || item === place.source -> true
            net > 0 -> item.net == net
            else -> item.net <= 0 && joined.getOrPut(item) { shapes(item).any { shape -> ends.any { it.collides(shape) } } }
        }

        private fun clearance(item: PlacedItem): Int = clearances.getOrPut(item) {
            val verdict = judge.verdict(ConstraintKind.CLEARANCE, place.source, item, layer)
            if (verdict.hasLeast) max(0, verdict.least - TOLERANCE) else 0
        }

        /** The ring of a hole, if there can be one, and else the hole. The hole of a pad counts in any case. */
        private fun shapes(item: PlacedItem): List<Shape> = when (item) {
            is PadItem -> listOfNotNull(item.shape(layer).takeIf { rings.canHaveRing(item, layer) }, item.hole)
            is ViaItem -> listOf(if (rings.canHaveRing(item, layer)) item.shape(layer) else item.hole)
            else -> listOfNotNull(item.shape(layer))
        }
    }
}

internal val ZoneItem.isTeardrop: Boolean get() = item.teardrop != null
