package dittotrace.footprint.libraries

import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.Nets
import dittotrace.board.PlacedPad
import dittotrace.board.SchematicOrigin
import dittotrace.board.TurnOver
import dittotrace.board.flipped
import dittotrace.board.placed
import dittotrace.geometry.Flip
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LibraryId

/** What a footprint in a library is called by where a part has its reference on a board. */
const val NO_REFERENCE: String = "REF**"

/** This footprint of a board as one for a library, called [name]: on the front, not turned, and without what the design made of it. */
fun Footprint.forLibrary(name: String = source.name): Footprint {
    val front = if (isOnBack) flipped(at, TurnOver(Flip.TOP_BOTTOM, Layer.MAX_COPPER)) else this
    val own = front.scaledInItself()
    return own.copy(
        source = LibraryId("", name),
        transform = Transform(),
        fields = own.fields.map {
            when (it.name) {
                FootprintField.REFERENCE -> it.withValue(NO_REFERENCE)
                FootprintField.VALUE -> it.withValue(name)
                else -> it
            }
        },
        pads = own.pads.map { it.copy(net = Nets.NONE, pinName = "", pinType = "", zoneLayers = null) },
        drawings = own.drawings.map { if (it is BoardShape) it.copy(net = Nets.NONE) else it },
        zones = own.zones.map { it.copy(net = Nets.NONE, fills = emptyMap()) },
        origin = SchematicOrigin(filters = origin.filters),
        componentClasses = emptyList(),
        attributes = attributes - Footprint.Attribute.NOT_FITTED,
        variants = emptyMap(),
        isPlaced = false,
        isLocked = false,
    )
}

/** This with the scale it has on the board in what it is made of. */
private fun Footprint.scaledInItself(): Footprint {
    if (transform.hasUnitScale) return this
    val scale = Transform(scaleX = transform.scaleX, scaleY = transform.scaleY)
    return copy(
        fields = fields.map { it.copy(text = it.text.placed(scale)) },
        pads = pads.map { pad -> PlacedPad(pad, scale).run { this.pad.copy(at = at) } },
        drawings = drawings.map { it.placed(scale) },
        points = points.map { it.placed(scale) },
        zones = zones.map { it.placed(scale) },
    )
}
