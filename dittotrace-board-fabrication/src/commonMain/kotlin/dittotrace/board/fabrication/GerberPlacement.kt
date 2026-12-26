package dittotrace.board.fabrication

import dittotrace.board.BoardDrawing
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.PlacedPad
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.PadItem
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.normalized180
import dittotrace.geometry.rotated
import dittotrace.gerber.ApertureFunction
import dittotrace.gerber.FlashedShape
import dittotrace.gerber.GerberWriter
import dittotrace.gerber.ItemAttributes
import dittotrace.gerber.PinName
import dittotrace.gerber.gerberField
import dittotrace.model.Layer
import dittotrace.syntax.formatSixDigits

/** Gerber files that say of each part where it goes, its value and its outline, one for each side that is wanted. */
fun gerberPlacementFiles(book: RuleBook, options: PlacementOptions, hasOutline: Boolean, stamp: ExportStamp): List<ExportedFile> {
    val parts = placedParts(book.facts, options.choice)
    val sides = listOf(Layer.FRONT_COPPER to options.choice.hasFront, Layer.BACK_COPPER to options.choice.hasBack)
    val origin = options.start.on(book.facts.board)
    return sides.filter { it.second }.map { (side, _) ->
        val desk = PlacementDesk(book, side, origin)
        desk.draw(parts.filter { it.footprint.layer == side }, hasOutline)
        ExportedFile(book.facts.view.texts.project.name + "-pnp_" + (if (desk.isBack) "bottom" else "top") + ".gbr", desk.file(stamp))
    }
}

private class PlacementDesk(private val book: RuleBook, private val side: Layer, private val origin: Point) {
    val isBack: Boolean = side == Layer.BACK_COPPER
    private val writer = GerberWriter(origin = origin)

    fun draw(parts: List<PlacedPart>, hasOutline: Boolean) {
        parts.forEach(::draw)
        if (hasOutline) drawOutline(parts)
    }

    fun file(stamp: ExportStamp): ByteArray {
        val name = if (isBack) "L${book.facts.board.layers.copperCount},Bot" else "L1,Top"
        val header = headerAttributes(book.facts, stamp, origin) + listOf("TF.FileFunction,Component,$name", "TF.FilePolarity,Positive")
        return writer.file(header, stamp.remark())
    }

    private fun draw(part: PlacedPart) {
        val item = ItemAttributes(ApertureFunction.PART_PLACE, part = part.reference, others = facts(part))
        writer.flash(FlashedShape.Circle(PLACE_SIZE), part.footprint.at, item)
        drawRoom(part, item)
        val pads = part.item.pads.filter { side in it.layers }
        val (first, others) = pads.partition { it.item.number == "1" || it.item.number == "A1" }
        fun pin(pad: PadItem, function: ApertureFunction) =
            item.copy(function = function, pin = PinName(part.reference, pad.item.number, pad.item.pinName))
        val diamond = FlashedShape.RegularPolygon(FIRST_PIN_SIZE, corners = 4, Angle.ZERO)
        for (pad in first) {
            writer.flash(diamond, pad.placed.at, pin(pad, ApertureFunction.PART_PIN))
        }
        for (pad in others) writer.flash(FlashedShape.Circle(PIN_SIZE), pad.placed.at, pin(pad, ApertureFunction.PART_PIN))
        writer.endGroup()
    }

    /** What a placing machine wants to know of a part. */
    private fun facts(part: PlacedPart): List<Pair<String, String>> {
        val footprint = part.footprint
        val mounting = when (footprint.mounting) {
            Footprint.Mounting.THROUGH_HOLE -> "TH"
            Footprint.Mounting.SURFACE -> "SMD"
            null -> "Other"
        }
        val turn = footprint.transform.rotation
        // Files turn a part on the back as it is seen from the front, about the other axis.
        val angle = (if (isBack) turn + Angle.HALF else turn).normalized180().degrees
        val texts = listOf("CFtp" to footprint.source.name, "CVal" to part.value, "CLbN" to footprint.source.library)
        return texts.filter { it.second.isNotEmpty() }.map { (name, text) -> name to gerberField(text) } +
            listOf("CMnt" to mounting, "CRot" to formatSixDigits(angle))
    }

    /** Draws the courtyard of a part, or where it has none a box around its pads. */
    private fun drawRoom(part: PlacedPart, item: ItemAttributes) {
        val courtyard = part.item.form.run { if (isBack) backCourtyard else frontCourtyard }
        val outlines = if (courtyard.isWhole) courtyard.area.polygons.map { it.outline }.filter { it.size > 0 } else emptyList()
        val drawn = outlines.ifEmpty { listOfNotNull(padsBox(part.footprint)) }
        val function = if (outlines.isEmpty()) ApertureFunction.PART_OUTLINE else ApertureFunction.PART_COURTYARD
        for (outline in drawn) writer.outline(outline, LINE_WIDTH, item.copy(function = function))
    }

    private fun padsBox(footprint: Footprint): Polyline? {
        if (footprint.pads.isEmpty()) return null
        val upright = footprint.transform.copy(offset = Point.ZERO, rotation = Angle.ZERO)
        val box = footprint.pads.fold(Box.EMPTY) { all, pad -> all.merged(PlacedPad(pad, upright).box) }
        val corners = listOf(
            Point(box.left, box.top),
            Point(box.left, box.bottom),
            Point(box.right, box.bottom),
            Point(box.right, box.top),
        )
        return Polyline(corners.map { it.rotated(footprint.transform.rotation) + footprint.at }, closed = true)
    }

    private fun drawOutline(parts: List<PlacedPart>) {
        val plot = DrawingPlot(LayerDesk(book, Layer.EDGE_CUTS, PlotOptions(), writer))
        book.facts.view.forEach { if (it is DrawnItem && it.parent == null && it.item is BoardDrawing) plot.draw(it) }
        for (part in parts) for (drawing in part.item.parts) if (drawing is DrawnItem && drawing.item is BoardShape) plot.draw(drawing)
    }

    private companion object {
        const val PLACE_SIZE = 300_000
        const val FIRST_PIN_SIZE = 360_000
        const val PIN_SIZE = 100_000
        const val LINE_WIDTH = 100_000
    }
}
