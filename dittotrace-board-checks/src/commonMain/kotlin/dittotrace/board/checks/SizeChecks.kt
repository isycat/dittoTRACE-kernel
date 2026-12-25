package dittotrace.board.checks

import dittotrace.board.BoardShape
import dittotrace.board.BoardTextBox
import dittotrace.board.LayerItem
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TrackArc
import dittotrace.board.Via
import dittotrace.board.length
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Verdict
import dittotrace.board.view.DimensionForm
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.Form
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TableForm
import dittotrace.board.view.TextBoxForm
import dittotrace.board.view.TextForm
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.drawing.Fill
import dittotrace.drawing.addTo
import dittotrace.drawing.covers
import dittotrace.geometry.Box
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.NearestPair
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Segment
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.covers
import dittotrace.geometry.deflate
import dittotrace.geometry.inflate
import dittotrace.geometry.nearestPoints
import dittotrace.geometry.resized
import dittotrace.geometry.rotated
import dittotrace.geometry.simplify
import dittotrace.geometry.subtract
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Severity
import dittotrace.model.copperStack
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The size that a check looks at: [what] it is and its [actual] value. With [namesRule] a report always names the rule. */
private class Size(val check: BoardCheck, val what: String, val actual: Int, val namesRule: Boolean = false, val suffix: String = "")

/** Reports the size of an [item] where [verdict] does not allow it, naming what sets the limit. */
private fun Desk.checkSize(item: PlacedItem, verdict: Verdict, size: Size, place: Place, layer: Layer) {
    if (verdict.isIgnored) return
    val actual = size.actual
    val least = "min ${size.what}"
    val detail = when {
        verdict.hasLeast && actual < verdict.least ->
            if (size.namesRule) verdict.broken(least, verdict.least, actual) else verdict.belowLeast(least, actual)
        verdict.hasMost && actual > verdict.most -> verdict.broken("max ${size.what}", verdict.most, actual)
        else -> return
    }
    report(size.check, listOf(item), place, layer, detail + size.suffix, verdict.rule)
}

/** Holes too small or too large. */
internal object HoleSizeCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.HOLE_SIZE, BoardCheck.MICROVIA_HOLE_SIZE)
    override val kinds = listOf(ConstraintKind.HOLE_SIZE)

    override fun check(item: PlacedItem, desk: Desk) {
        when (item) {
            is PadItem -> {
                val size = item.item.stack.drill?.size ?: return
                val minor = min(size.x, size.y)
                if (minor == 0) return
                val major = max(size.x, size.y)
                val verdict = desk.verdict(ConstraintKind.HOLE_SIZE, item)
                val isSmall = verdict.hasLeast && minor < verdict.least
                val radius = Point((if (isSmall == size.x <= size.y) size.x else 0) / 2, 0)
                desk.check(BoardCheck.HOLE_SIZE, item, verdict, if (isSmall) minor else major, radius)
            }
            is ViaItem -> {
                val check = if (item.item.kind == Via.Kind.MICRO) BoardCheck.MICROVIA_HOLE_SIZE else BoardCheck.HOLE_SIZE
                val drill = desk.scope.drill(item)
                desk.check(check, item, desk.verdict(ConstraintKind.HOLE_SIZE, item), drill, Point(drill / 2, 0))
            }
            else -> Unit
        }
    }

    private fun Desk.check(check: BoardCheck, item: PlacedItem, verdict: Verdict, size: Int, radius: Point) = checkSize(
        item,
        verdict,
        Size(check, "hole", size),
        Place(item.place, Violation.Span(item.place, item.place - radius)),
        Layer.UNDEFINED,
    )
}

/** Tracks too narrow, too wide, too short or too long. */
internal object TrackSizeCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.TRACK_WIDTH, BoardCheck.TRACK_SEGMENT_LENGTH)
    override val kinds = listOf(ConstraintKind.TRACK_WIDTH, ConstraintKind.TRACK_SEGMENT_LENGTH)

    override fun check(item: PlacedItem, desk: Desk) {
        if (item !is TrackItem) return
        val track = item.item
        val place = Place(if (track is TrackArc) track.start else Segment(track.start, track.end).center)
        val book = desk.scope.book
        if (book.has(ConstraintKind.TRACK_WIDTH)) {
            val verdict = desk.verdict(ConstraintKind.TRACK_WIDTH, item, null, track.layer)
            desk.checkSize(item, verdict, Size(BoardCheck.TRACK_WIDTH, "width", track.width), place, track.layer)
        }
        if (book.has(ConstraintKind.TRACK_SEGMENT_LENGTH)) {
            val verdict = desk.verdict(ConstraintKind.TRACK_SEGMENT_LENGTH, item, null, track.layer)
            desk.checkSize(item, verdict, Size(BoardCheck.TRACK_SEGMENT_LENGTH, "length", track.length.toInt()), place, track.layer)
        }
    }
}

/** The layers where the rules for the copper that a stack has on [shapeLayer] hold: all with such a ring, where they are alike. */
private fun CheckScope.ruleLayers(item: PlacedItem, shapeLayer: Layer): List<Layer> {
    if (item.stack?.mode != PadStack.Mode.SAME) return listOf(shapeLayer)
    return copper.copperStack().filter { hasRing(item, it) && (it == shapeLayer || !isMachined(item, it)) }.ifEmpty { listOf(shapeLayer) }
}

/** The layers that stand for all different copper of a stack. */
private fun CheckScope.shapeLayers(stack: PadStack): List<Layer> = when (stack.mode) {
    PadStack.Mode.SAME -> listOf(Layer.FRONT_COPPER)
    PadStack.Mode.FRONT_INNER_BACK -> listOf(Layer.FRONT_COPPER, Layer.inner(1), Layer.BACK_COPPER)
    PadStack.Mode.PER_LAYER -> copper.copperStack()
}

/** Whether the copper that [shapeLayer] stands for is any of the [via]'s. */
private fun CheckScope.isShapeOf(via: ViaItem, shapeLayer: Layer): Boolean =
    via.item.stack.mode == PadStack.Mode.SAME || (shapeLayer in copper && via.item.isOn(shapeLayer))

private fun CheckScope.suffix(stack: PadStack, layer: Layer): String = when {
    stack.mode == PadStack.Mode.SAME -> ""
    layer.isOuterCopper || stack.mode == PadStack.Mode.PER_LAYER -> " on ${facts.layerName(layer)}"
    else -> " on Inner Layers"
}

private fun Desk.rank(verdict: Verdict, check: BoardCheck): Severity = verdict.severity ?: scope.settings.severity(check)

/** Vias too small or too large. */
internal object ViaSizeCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.VIA_DIAMETER)
    override val kinds = listOf(ConstraintKind.VIA_DIAMETER)
    override val readsJoints: Boolean get() = true

    override fun isNeeded(scope: CheckScope): Boolean = scope.book.has(ConstraintKind.VIA_DIAMETER)

    override fun check(item: PlacedItem, desk: Desk) {
        if (item !is ViaItem) return
        val scope = desk.scope
        for (shapeLayer in scope.shapeLayers(item.item.stack)) {
            if (!scope.isShapeOf(item, shapeLayer)) continue
            val width = item.item.width(shapeLayer)
            val (layer, verdict) = desk.worst(scope.ruleLayers(item, shapeLayer), BoardCheck.VIA_DIAMETER) { layer ->
                desk.verdict(ConstraintKind.VIA_DIAMETER, item, null, layer).takeIf { it.isBrokenBy(width) }
            } ?: continue
            val suffix = scope.suffix(item.item.stack, shapeLayer)
            desk.checkSize(item, verdict, Size(BoardCheck.VIA_DIAMETER, "diameter", width, suffix = suffix), Place(item.place), layer)
        }
    }
}

private fun Verdict.isBrokenBy(size: Int): Boolean = !isIgnored && ((hasLeast && size < least) || (hasMost && size > most))

/** The first of [layers] with the worst of the verdicts that [broken] gives. */
private inline fun Desk.worst(layers: List<Layer>, check: BoardCheck, broken: (Layer) -> Verdict?): Pair<Layer, Verdict>? {
    var worst: Pair<Layer, Verdict>? = null
    for (layer in layers) {
        val verdict = broken(layer) ?: continue
        if (worst == null || rank(verdict, check) > rank(worst.second, check)) worst = layer to verdict
        if (rank(worst.second, check) == Severity.ERROR) break
    }
    return worst
}

/** Rings of copper about plated holes that are too narrow or too wide. */
internal object RingCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.ANNULAR_WIDTH)
    override val kinds = listOf(ConstraintKind.ANNULAR_WIDTH)
    override val readsJoints: Boolean get() = true

    override fun isNeeded(scope: CheckScope): Boolean = scope.book.has(ConstraintKind.ANNULAR_WIDTH)

    override fun check(item: PlacedItem, desk: Desk) {
        val scope = desk.scope
        val stack = item.stack ?: return
        if (item is PadItem && (item.hole == null || item.item.kind != Pad.Kind.PLATED_HOLE)) return
        val twins = if (item is PadItem) item.twins() else emptyList()
        for (shapeLayer in scope.shapeLayers(stack)) {
            if (item is ViaItem && !scope.isShapeOf(item, shapeLayer)) continue
            val layers = if (twins.isEmpty()) scope.ruleLayers(item, shapeLayer) else listOf(shapeLayer)
            val spans = HashMap<Layer, Violation.Span>()
            val (layer, verdict) = desk.worst(layers, BoardCheck.ANNULAR_WIDTH) { layer ->
                val verdict = desk.verdict(ConstraintKind.ANNULAR_WIDTH, item, null, layer)
                val span = narrowest(item, twins, layer, verdict, scope)
                spans[layer] = span
                verdict.takeIf { it.isBrokenBy(span.width) }
            } ?: continue
            report(item, verdict, spans.getValue(layer), layer, desk)
        }
    }

    /** Where the ring of [item] on a [layer] is narrowest, as far as the [verdict] needs to know. */
    private fun narrowest(item: PlacedItem, twins: List<PadItem>, layer: Layer, verdict: Verdict, scope: CheckScope): Violation.Span {
        val span = when (item) {
            is ViaItem -> Violation.Span(
                item.place - Point(scope.drill(item) / 2, 0),
                item.place - Point(item.item.width(layer) / 2, 0),
            )
            is PadItem -> RingMeasure(item, layer, twins, scope.settings.maxError).narrowest(verdict)
            else -> null
        }
        return span ?: Violation.Span(Point.ZERO, Point.ZERO)
    }

    private val Violation.Span.width: Int get() = (to - from).length

    private fun report(item: PlacedItem, verdict: Verdict, span: Violation.Span, layer: Layer, desk: Desk) {
        val suffix = item.stack?.let { desk.scope.suffix(it, layer) }.orEmpty()
        val isWide = verdict.hasMost && span.width > verdict.most
        val detail = if (isWide) {
            verdict.broken("max annular width", verdict.most, span.width)
        } else {
            verdict.broken("min annular width", verdict.least, span.width) + suffix
        }
        desk.report(BoardCheck.ANNULAR_WIDTH, listOf(item), Place(item.place, span), layer, detail, verdict.rule)
    }

    /** The other pads of the footprint that have the same number. */
    private fun PadItem.twins(): List<PadItem> = parent?.pads?.filter { it.key != key && it.item.number == item.number }.orEmpty()
}

/** The ring of [pad] on a [layer]. Copper of its [twins] that overlaps it widens it, and their holes narrow it. */
private class RingMeasure(private val pad: PadItem, private val layer: Layer, private val twins: List<PadItem>, private val error: Int) {
    private val shape = pad.item.stack.shape(layer)
    private val at = pad.placed.at

    /** Where the ring is narrowest; null where it has none. */
    fun narrowest(verdict: Verdict): Violation.Span? {
        val simple = if (shape.offset == Point.ZERO) alongAxes() else null
        val box = pad.shape(layer).box
        val overlapping = twins.filter { layer in it.item.layers && it.shape(layer).box.intersects(box) }
        val isEnough = when {
            simple == null || !isSimple -> false
            overlapping.isEmpty() -> true
            // Copper that is added can only widen a ring that is wide enough already.
            !verdict.hasLeast || verdict.hasMost || overlapping.any { it.changes(box) } -> false
            else -> pad.isRound || (simple.to - simple.from).length >= verdict.least
        }
        return if (isEnough) simple else measured(verdict) ?: simple
    }

    /** Whether the ring is narrowest along one of the axes of the pad. */
    private val isSimple: Boolean get() = when (shape.kind) {
        PadShape.Kind.CIRCLE, PadShape.Kind.OVAL, PadShape.Kind.RECTANGLE, PadShape.Kind.ROUNDED_RECTANGLE -> true
        PadShape.Kind.CHAMFERED_RECTANGLE -> shape.chamferRatio <= SMALL_CHAMFER
        else -> false
    }

    /** Whether the hole of this narrows the copper in [box], or its own copper covers that whole. */
    private fun PadItem.changes(box: Box): Boolean = hole?.box?.intersects(box) == true || box in shape(layer).box

    private val PadItem.isRound: Boolean get() = shape.kind == PadShape.Kind.CIRCLE

    private fun alongAxes(): Violation.Span {
        val size = shape.size
        val drill = pad.item.stack.drill?.size ?: Point.ZERO
        val across = ((size.x - drill.x) / 2.0).rounded()
        val along = ((size.y - drill.y) / 2.0).rounded()
        val (from, to) = if (along <
            across
        ) {
            Point(0, drill.y / 2) to Point(0, size.y / 2)
        } else {
            Point(drill.x / 2, 0) to Point(size.x / 2, 0)
        }
        return Violation.Span((at - from).rotated(at, pad.placed.angle), (at - to).rotated(at, pad.placed.angle))
    }

    private fun measured(verdict: Verdict): Violation.Span? {
        val hole = pad.hole ?: return null
        val copper = PolygonSet()
        pad.addTo(copper, layer, 0, error, ErrorSide.INSIDE)
        if (twins.isNotEmpty()) {
            if (!verdict.hasLeast) return null
            val holes = PolygonSet()
            for (twin in twins) {
                twin.addTo(copper, layer, 0, error, ErrorSide.OUTSIDE)
                twin.hole?.addTo(holes, error, ErrorSide.INSIDE)
            }
            copper.subtract(holes)
        }
        if (!copper.covers(at)) return Violation.Span(at, at)
        return copper.outlineTo(hole)
    }

    /** From where the outline of this is the nearest to the edge of [hole], to that edge. */
    private fun PolygonSet.outlineTo(hole: ThickSegment): Violation.Span? {
        val pair = NearestPair()
        var nearest: Violation.Span? = null
        var least = Long.MAX_VALUE
        for (line in polygons.flatMap { it.contours }) {
            for (i in 0 until line.segmentCount) {
                line.segment(i).nearestPoints(hole.segment, pair)
                if (pair.squaredDistance >= least) continue
                least = pair.squaredDistance
                val outwards = pair.first - pair.second
                nearest = Violation.Span(pair.first, pair.second + outwards.resized(min(hole.width / 2, outwards.length)))
            }
        }
        return nearest
    }

    private companion object {
        const val SMALL_CHAMFER = 0.3
    }
}

/** Lines of drawings that are too thin or too thick. */
internal object LineWidthCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.LINE_WIDTH)
    override val kinds = listOf(ConstraintKind.LINE_WIDTH)

    override fun isNeeded(scope: CheckScope): Boolean = scope.book.has(ConstraintKind.LINE_WIDTH)

    override fun check(item: PlacedItem, desk: Desk) {
        val source = item.item
        val width = when {
            source is BoardTextBox && source.hasBorder -> source.border.width
            source is BoardShape && source.graphic.fill.kind == Fill.Kind.NONE -> source.graphic.stroke.width
            else -> return
        }
        val layer = (source as LayerItem).layer
        val verdict = desk.verdict(ConstraintKind.LINE_WIDTH, item, null, layer)
        desk.checkSize(item, verdict, Size(BoardCheck.LINE_WIDTH, "width", width, namesRule = true), Place(item.place), layer)
    }
}

/** Texts too small, too large, with lines too thin or too thick, or mirrored on the wrong side. */
internal object TextCheck : ItemCheck() {
    override val finds =
        listOf(
            BoardCheck.LINE_WIDTH,
            BoardCheck.TEXT_HEIGHT,
            BoardCheck.MIRRORED_TEXT_ON_FRONT_LAYER,
            BoardCheck.UNMIRRORED_TEXT_ON_BACK_LAYER,
        )
    override val kinds = listOf(ConstraintKind.LINE_WIDTH, ConstraintKind.TEXT_HEIGHT)

    private const val COARSE_ERROR = 20_000
    private const val LARGEST_LOSS = 0.1

    override fun isOutdated(scope: CheckScope, older: CheckScope): Boolean = scope.outline !== older.outline

    override fun check(item: PlacedItem, desk: Desk) {
        if (item !is DrawnItem || !item.isVisible) return
        val layer = (item.item as? LayerItem)?.layer ?: return
        val texts = item.form.texts.filter { it.text.isNotEmpty() }
        if (texts.isEmpty() || layer !in desk.scope.board.layers.enabled || !desk.scope.isOnBoard(item)) return
        val place = Place(item.place)
        for (text in texts) {
            checkPen(item, text, layer, place, desk)
            val height = desk.verdict(ConstraintKind.TEXT_HEIGHT, item, null, layer)
            desk.checkSize(item, height, Size(BoardCheck.TEXT_HEIGHT, "height", text.format.size.y, namesRule = true), place, layer)
            if (text.format.isMirrored &&
                layer in LayerSet.FRONT
            ) {
                desk.report(BoardCheck.MIRRORED_TEXT_ON_FRONT_LAYER, listOf(item), place, layer)
            }
            if (!text.format.isMirrored &&
                layer in LayerSet.BACK
            ) {
                desk.report(BoardCheck.UNMIRRORED_TEXT_ON_BACK_LAYER, listOf(item), place, layer)
            }
        }
    }

    private fun checkPen(item: PlacedItem, text: TextForm, layer: Layer, place: Place, desk: Desk) {
        val verdict = desk.verdict(ConstraintKind.LINE_WIDTH, item, null, layer)
        if (verdict.isIgnored) return
        val glyphs = text.glyphOutlines()
        if (glyphs == null) {
            desk.checkSize(item, verdict, Size(BoardCheck.LINE_WIDTH, "thickness", text.format.penWidth(), namesRule = true), place, layer)
        } else if (verdict.floor > 0 && glyphs.any { it.isThinnerThan(verdict.least) }) {
            val detail = "TrueType font characters with insufficient stroke weight"
            desk.report(BoardCheck.LINE_WIDTH, listOf(item), place, layer, detail, verdict.rule)
        }
    }

    /** Whether the glyph breaks up or loses much when what is thinner than [width] is taken off. */
    private fun PolygonSet.isThinnerThan(width: Int): Boolean {
        if (outlineCount == 0) return false
        val left = copy()
        left.deflate(width / 2, CornerStyle.CHAMFERED, COARSE_ERROR)
        left.simplify()
        if (left.outlineCount != outlineCount || left.polygons.sumOf { it.holeCount } != polygons.sumOf { it.holeCount }) return true
        if (area == 0.0) return false
        left.inflate(width / 2, CornerStyle.CHAMFERED, COARSE_ERROR, true)
        return abs(left.area - area) / area > LARGEST_LOSS
    }
}

/** The texts that something drawn shows. */
internal val Form.texts: List<TextForm> get() = when (this) {
    is TextForm -> listOf(this)
    is TextBoxForm -> listOf(text)
    is TableForm -> cells.map { it.text }
    is DimensionForm -> listOfNotNull(text)
    else -> emptyList()
}
