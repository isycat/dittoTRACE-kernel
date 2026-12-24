package dittotrace.board.checks

import dittotrace.board.BoardShape
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Verdict
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.Point
import dittotrace.geometry.Shape
import dittotrace.geometry.collides
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.math.max

/**
 * Whether the silkscreen keeps clear of itself, of where there is no solder mask, and of what else is on its side. Two items
 * are reported once, for the first of [PAIRS] on which they are too near.
 */
internal object SilkCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.SILK_CLEARANCE, BoardCheck.SILK_OVER_MASK)
    override val kinds = listOf(ConstraintKind.SILK_CLEARANCE)

    private class LayerPair(val silk: Layer, val other: Layer)

    private val PAIRS =
        targets(Layer.FRONT_SILK, Layer.FRONT_MASK, LayerSet.FRONT, Layer.FRONT_COPPER) +
            targets(Layer.BACK_SILK, Layer.BACK_MASK, LayerSet.BACK, Layer.BACK_COPPER)

    private fun targets(silk: Layer, mask: Layer, side: LayerSet, copper: Layer): List<LayerPair> {
        val others = side - LayerSet.ALL_COPPER - silk - mask + copper + Layer.EDGE_CUTS + Layer.MARGIN
        return (listOf(silk, mask) + others).map { LayerPair(silk, it) }
    }

    override fun reach(scope: CheckScope): Int = scope.reach(ConstraintKind.SILK_CLEARANCE) + scope.widestOpening

    override fun isOutdated(scope: CheckScope, older: CheckScope): Boolean = scope.outline !== older.outline

    override fun check(item: PlacedItem, desk: Desk) {
        if (!item.isDrawn) return
        val scope = desk.scope
        val near = item.box.inflated(reach(scope))
        for ((number, pair) in PAIRS.withIndex()) {
            if (pair.silk !in scope.silk) continue
            if (pair.silk in item.layers) {
                val isOnBoard = scope.isOnBoard(item)
                scope.view.forEach(pair.other, near) { other ->
                    if (!other.isDrawn || !desk.isMine(other)) return@forEach
                    if (pair.other == pair.silk) {
                        // Which of the two is looked at as silkscreen must not depend on where the check started.
                        val (first, second) = if (item.key < other.key) item to other else other to item
                        if (scope.isOnBoard(first)) check(first, second, number, desk) else check(second, first, number, desk)
                    } else if (isOnBoard) {
                        check(item, other, number, desk)
                    }
                }
            }
            if (pair.other != pair.silk && pair.other in item.layers) {
                scope.view.forEach(pair.silk, near) { other ->
                    if (other.isDrawn && desk.isMine(other) && scope.isOnBoard(other)) check(other, item, number, desk)
                }
            }
        }
    }

    /** Something on silkscreen, [other] that is too near to it on another layer, and how near. */
    private class Hit(val silk: Shape, val other: Shape, val verdict: Verdict, val least: Int, val distance: Int, val at: Point)

    private fun check(silk: PlacedItem, other: PlacedItem, number: Int, desk: Desk) {
        val isOfOneFootprint = silk.item is BoardShape && other.item is BoardShape && silk.parent === other.parent
        if (isOfOneFootprint) return
        val pair = PAIRS[number]
        val hit = hit(silk, other, pair, desk) ?: return
        val isKnown = (0 until number).any { hit(silk, other, PAIRS[it], desk) != null || hit(other, silk, PAIRS[it], desk) != null }
        val isSecondWay = pair.silk != pair.other && other.key < silk.key && hit(other, silk, pair, desk) != null
        if (isKnown || isSecondWay) return
        val detail = if (hit.least > 0) hit.verdict.broken("clearance", hit.least, hit.distance) else ""
        val place = desk.between(hit.silk, hit.other, hit.distance, hit.at)
        val items = if (pair.other != pair.silk || silk.item.id <= other.item.id) listOf(silk, other) else listOf(other, silk)
        desk.report(pair.check, items, place, pair.other, detail, hit.verdict.rule)
    }

    private val LayerPair.check: BoardCheck get() = if (other.isMask) BoardCheck.SILK_OVER_MASK else BoardCheck.SILK_CLEARANCE

    private fun hit(silk: PlacedItem, other: PlacedItem, on: LayerPair, desk: Desk): Hit? {
        val scope = desk.scope
        if (on.silk !in silk.layers || on.other !in other.layers || !desk.wants(on.check) || !scope.isOnBoard(silk)) return null
        val target = target(other, on, desk) ?: return null
        val shape = silk.shape(on.silk) ?: return null
        val verdict = desk.verdict(ConstraintKind.SILK_CLEARANCE, silk, other, on.other)
        var least = if (verdict.isIgnored || verdict.isEmpty) -1 else verdict.floor
        if (on.other.isMask && scope.board.setup.minMaskWidth <= 0) least = max(least, 0)
        if (least < 0 || !shape.collides(target, least, desk.contact)) return null
        return Hit(shape, target, verdict, least, desk.contact.distance, desk.contact.at)
    }

    /** What to keep clear of: only the hole of a via that the mask covers. */
    private fun target(item: PlacedItem, on: LayerPair, desk: Desk): Shape? {
        val scope = desk.scope
        val layer = on.other
        if (item is ViaItem && scope.isTented(item, on.silk == Layer.FRONT_SILK)) return item.hole
        val shape = if (layer.isMask) desk.openings.shape(item, layer) else scope.shape(item, layer)
        val hole = if (scope.isMachined(item, layer)) scope.hole(item, layer) else null
        return if (hole == null || shape == null) shape else CompoundShape(listOf(shape, hole))
    }
}
