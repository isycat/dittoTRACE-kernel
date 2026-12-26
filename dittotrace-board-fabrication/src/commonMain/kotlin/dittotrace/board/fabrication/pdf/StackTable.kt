package dittotrace.board.fabrication.pdf

import dittotrace.board.BoardShape
import dittotrace.board.StackLayer
import dittotrace.board.StackSheet
import dittotrace.board.rules.BoardFacts
import dittotrace.board.view.DrawnItem
import dittotrace.drawing.Color
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.model.Layer
import dittotrace.pdf.PdfPath
import dittotrace.pdf.PdfPen
import dittotrace.syntax.formatPlaces

/** Draws the size of a board, its finish and the layers that it is made of. */
internal class StackTable(private val facts: BoardFacts) {
    private val board = facts.board
    private val stackup = board.stackup.fittedTo(board.layers.enabled, board.setup.thickness)

    /** The room that the table takes from the corner of the page on, with a margin. */
    val size: Point get() = Point(RIGHT + LEFT, TOP + (general().size + 2 + stackup.layers.sumOf { it.sheets.size }) * STEP + LEFT)

    fun draw(pen: PdfPen, color: Color) {
        var y = TOP
        fun row(cells: List<Pair<Int, String>>, isBold: Boolean = false) {
            for ((x, text) in cells) pen.draw(text, Point(x, y), format(isBold), color)
            y += STEP
        }
        for ((name, value) in general()) row(listOf(LEFT to name, VALUES to value))
        y += STEP
        row(COLUMNS.zip(HEADS), isBold = true)
        val line = PdfPath().also { it.add(Segment(Point(LEFT, y - STEP / 2), Point(RIGHT, y - STEP / 2))) }
        pen.page.stroke(line, PEN)
        for (layer in stackup.layers) for (sheet in layer.sheets) row(COLUMNS.zip(cells(layer, sheet)))
    }

    private fun format(isBold: Boolean) =
        TextFormat(Point(SIZE, SIZE), thickness = PEN, horizontal = HorizontalAlign.LEFT, vertical = VerticalAlign.CENTER, isBold = isBold)

    private fun general(): List<Pair<String, String>> {
        var outline = Box.EMPTY
        facts.view.forEach { if (it is DrawnItem && (it.item as? BoardShape)?.layer == Layer.EDGE_CUTS) outline = outline.merged(it.box) }
        val size = if (outline.isEmpty) "" else "${millimetres(outline.width.toInt())} x ${millimetres(outline.height.toInt())}"
        return listOf(
            "Size" to size,
            "Thickness" to millimetres(board.setup.thickness),
            "Copper layers" to board.layers.copperCount.toString(),
            "Copper finish" to stackup.finish,
            "Controlled impedance" to if (stackup.hasDielectricConstraints) "Yes" else "No",
            "Plated edges" to if (stackup.hasEdgePlating) "Yes" else "No",
        )
    }

    private fun cells(layer: StackLayer, sheet: StackSheet): List<String> = listOf(
        if (layer.layer == Layer.UNDEFINED) "Dielectric ${layer.dielectric}" else board.layers.name(layer.layer),
        layer.typeName,
        if (layer.hasMaterial) sheet.material else "",
        if (layer.hasThickness) millimetres(sheet.thickness) else "",
        if (layer.hasColor) sheet.color else "",
        if (layer.hasEpsilon) formatPlaces(sheet.epsilon, 2) else "",
        if (layer.hasLossTangent) formatPlaces(sheet.lossTangent, LOSS_PLACES) else "",
    )

    private fun millimetres(length: Int) = formatPlaces(length / NANOMETRES, LENGTH_PLACES).trimEnd('0').trimEnd('.') + " mm"

    private companion object {
        const val NANOMETRES = 1e6
        const val LENGTH_PLACES = 4
        const val LOSS_PLACES = 3
        const val SIZE = 2_000_000
        const val PEN = 200_000
        const val STEP = 4_000_000
        const val TOP = 25_000_000
        const val LEFT = 20_000_000
        const val VALUES = 70_000_000
        const val RIGHT = 277_000_000
        val HEADS = listOf("Layer", "Type", "Material", "Thickness", "Colour", "Epsilon r", "Loss tangent")
        val COLUMNS = listOf(20, 62, 122, 162, 192, 224, 250).map { it * NANOMETRES.toInt() }
    }
}
