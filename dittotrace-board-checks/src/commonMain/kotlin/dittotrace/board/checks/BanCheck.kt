package dittotrace.board.checks

import dittotrace.board.Barcode
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.GeneratedTable
import dittotrace.board.RuleArea
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Rule
import dittotrace.board.rules.Verdict
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.collides
import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** Whether there is anything where a rule, or an area of the board, bans it. */
internal object BanCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.NOT_ALLOWED, BoardCheck.ON_BOARD_EDGE)
    override val kinds = listOf(ConstraintKind.DISALLOW)

    override fun watches(item: PlacedItem): Boolean = true

    override fun layersTouched(item: PlacedItem, scope: CheckScope): LayerSet =
        if ((item as? ZoneItem)?.item?.rule != null) LayerSet.ALL else LayerSet.NONE

    override fun check(item: PlacedItem, desk: Desk) {
        if (Layer.EDGE_CUTS in item.layers && item.isTextual) {
            desk.report(BoardCheck.ON_BOARD_EDGE, listOf(item), Place(item.place), Layer.EDGE_CUTS)
        }
        if (!desk.wants(BoardCheck.NOT_ALLOWED) || (item as? ZoneItem)?.item?.rule?.isBan == true) return
        if (item is TrackItem) checkTrack(item, desk)
        report(item, desk.verdict(ConstraintKind.DISALLOW, item), desk)
        if (item.hole != null) report(item, desk.judge.verdict(ConstraintKind.DISALLOW, item, isAboutHole = true), desk)
    }

    private val RuleArea.isBan: Boolean get() = forbidsTracks || forbidsVias || forbidsPads || forbidsFills || forbidsFootprints

    private val PlacedItem.isTextual: Boolean get() = when (item) {
        is BoardText, is BoardTextBox, is BoardTable, is GeneratedTable, is Barcode, is Dimension -> true
        else -> false
    }

    /** Each area that a track must not touch is told apart. */
    private fun checkTrack(track: TrackItem, desk: Desk) {
        val layer = track.item.layer
        val shape = checkNotNull(track.shape(layer))
        desk.scope.view.forEach(layer, track.box) { area ->
            val contact = desk.contact
            if (area is ZoneItem && area.item.rule?.forbidsTracks == true && area.outline.collides(shape, 0, contact)) {
                desk.report(BoardCheck.NOT_ALLOWED, listOf(track), Place(contact.at), layer)
            }
        }
    }

    private fun report(item: PlacedItem, verdict: Verdict, desk: Desk) {
        val rule = verdict.rule ?: return
        if (verdict.constraint?.banned.isNullOrEmpty() || verdict.isIgnored || (item is TrackItem && rule.isImplicit)) return
        val layer = item.layers.singleOrNull() ?: Layer.UNDEFINED
        var at = item.place
        if (rule.origin == Rule.Origin.KEEPOUT) {
            val shape = item.shape(item.layers.firstOrNull() ?: Layer.UNDEFINED)
            if (shape != null && verdict.area?.outline?.collides(shape, 0, desk.contact) == true) at = desk.contact.at
        }
        desk.report(BoardCheck.NOT_ALLOWED, listOf(item), Place(at), layer, verdict.title, rule)
    }
}
