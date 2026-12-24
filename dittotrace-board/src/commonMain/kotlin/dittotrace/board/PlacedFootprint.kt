package dittotrace.board

import dittotrace.geometry.Box

/** What is in a footprint, where that puts it on the board. */
class PlacedFootprint(val footprint: Footprint) {
    val pads: List<PlacedPad> = footprint.pads.map { PlacedPad(it, footprint.transform) }

    val fields: List<BoardText> by lazy(LazyThreadSafetyMode.PUBLICATION) { footprint.fields.map { it.text.placed(footprint.transform) } }

    val drawings: List<BoardDrawing> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        footprint.drawings.map { it.placed(footprint.transform) }
    }

    val zones: List<Zone> by lazy(LazyThreadSafetyMode.PUBLICATION) { footprint.zones.map { it.placed(footprint.transform) } }

    val points: List<ReferencePoint> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        footprint.points.map { it.placed(footprint.transform) }
    }

    val padBox: Box by lazy(LazyThreadSafetyMode.PUBLICATION) { pads.fold(Box.EMPTY) { box, pad -> box.merged(pad.box) } }
}
