package dittotrace.board

import dittotrace.barcode.Redundancy
import dittotrace.drawing.Color
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Margins
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.model.Bytes
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid

/** A shape. One on copper can be part of a net, and can be free of solder mask. */
data class BoardShape(
    override val id: Uuid,
    val graphic: Graphic,
    override val layer: Layer,
    override val net: Int = Nets.NONE,
    val hasMaskOpening: Boolean = false,
    val maskMargin: Int? = null,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LayerItem,
    BoardDrawing,
    NetItem {
    val figure: Figure get() = graphic.figure

    override val layers: LayerSet get() = layersWithMask(layer, hasMaskOpening)
}

/** [layer], and the solder mask over it where that [opens][hasMaskOpening]. */
internal fun layersWithMask(layer: Layer, hasMaskOpening: Boolean): LayerSet = LayerSet.of(layer).let { own ->
    when {
        !hasMaskOpening -> own
        layer == Layer.FRONT_COPPER -> own + Layer.FRONT_MASK
        layer == Layer.BACK_COPPER -> own + Layer.BACK_MASK
        else -> own
    }
}

/** The outlines of a text as they were drawn with a font that may not be here: those of [text] turned by [angle]. */
class DrawnText(val text: String, val angle: Angle, val polygons: List<Polyline>)

/** A text at a point. */
data class BoardText(
    override val id: Uuid,
    val content: StyledText,
    val at: Point,
    override val layer: Layer,
    /** Whether the text is cut out of a filled field. */
    val isKnockout: Boolean = false,
    val drawn: DrawnText? = null,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LayerItem,
    BoardDrawing

/** A text of a footprint with a name of its own, as its reference. */
data class FootprintField(val name: String, val text: BoardText, val isVisible: Boolean = true) {
    val value: String get() = text.content.text

    fun withValue(value: String): FootprintField =
        if (value == this.value) this else copy(text = text.copy(content = text.content.copy(text = value), drawn = null))

    companion object {
        const val REFERENCE: String = "Reference"
        const val VALUE: String = "Value"
        const val DATASHEET: String = "Datasheet"
        const val DESCRIPTION: String = "Description"
    }
}

/** A text broken into lines to stay in [outline], a rectangle or a polygon, [margins] in from its sides. */
data class BoardTextBox(
    override val id: Uuid,
    val content: StyledText,
    val outline: Figure,
    val margins: Margins,
    override val layer: Layer,
    val hasBorder: Boolean = true,
    val border: Stroke = Stroke(),
    val isKnockout: Boolean = false,
    val drawn: DrawnText? = null,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LayerItem,
    BoardDrawing

/** One cell of a table. It covers [columnSpan] columns and [rowSpan] rows, and one of 0 is covered by another cell. */
data class BoardTableCell(val box: BoardTextBox, val columnSpan: Int = 1, val rowSpan: Int = 1)

/** The lines and sizes of a table and its [cells] row by row. */
data class TableBody(
    val columnWidths: List<Int>,
    val rowHeights: List<Int>,
    val cells: List<BoardTableCell>,
    val hasBorder: Boolean = true,
    val hasHeaderLine: Boolean = true,
    val border: Stroke = Stroke(),
    val hasRowLines: Boolean = true,
    val hasColumnLines: Boolean = true,
    val separators: Stroke = Stroke(),
) {
    val columnCount: Int get() = columnWidths.size
    val rowCount: Int get() = rowHeights.size

    fun cell(row: Int, column: Int): BoardTableCell = cells[row * columnCount + column]
}

/** A table of texts. */
data class BoardTable(
    override val id: Uuid,
    val body: TableBody,
    override val layer: Layer,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LayerItem,
    BoardDrawing

/** A picture, [scale] times its own size. */
data class BoardPicture(
    override val id: Uuid,
    val at: Point,
    val image: Bytes,
    override val layer: Layer,
    val scale: Double = 1.0,
    val rotation: Angle = Angle.ZERO,
    val opacity: Double = 1.0,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LayerItem,
    BoardDrawing

/** A code that machines read. */
data class Barcode(
    override val id: Uuid,
    val at: Point,
    override val layer: Layer,
    val text: String,
    val kind: Kind = Kind.QR,
    val angle: Angle = Angle.ZERO,
    val size: Point = Point(DEFAULT_SIZE, DEFAULT_SIZE),
    val textHeight: Int = DEFAULT_TEXT_HEIGHT,
    val redundancy: Redundancy = Redundancy.LOW,
    val showsText: Boolean = true,
    val isKnockout: Boolean = false,
    val margin: Point = Point.ZERO,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LayerItem,
    BoardDrawing {
    enum class Kind { CODE_39, CODE_128, DATA_MATRIX, QR, MICRO_QR }

    private companion object {
        const val DEFAULT_SIZE = 40_000_000
        const val DEFAULT_TEXT_HEIGHT = 1_500_000
    }
}

/** A place to measure and snap to. */
data class ReferencePoint(
    override val id: Uuid,
    val at: Point,
    override val layer: Layer,
    val size: Int = 1_000_000,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LayerItem

/** A cross in a circle by which layers are put over each other. */
data class AlignmentTarget(
    override val id: Uuid,
    val at: Point,
    override val layer: Layer,
    val size: Int = 5_000_000,
    val width: Int = 0,
    val isSlanted: Boolean = false,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LayerItem,
    BoardDrawing

/** A grid of its own for a part of the board. */
data class LocalGrid(
    override val id: Uuid,
    val at: Point,
    val pitch: Pitch,
    val rotation: Angle = Angle.ZERO,
    val priority: Int = 0,
    /** How many lines there are from one that stands out to the next; 0 where none does. */
    val tickInterval: Int = 0,
    val guidesCursor: Boolean = true,
    val guidesTracks: Boolean = true,
    val guidesFootprints: Boolean = true,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : BoardDrawing {
    override val layers: LayerSet get() = LayerSet.NONE

    /** How far the grid reaches and how far apart its lines are. */
    sealed interface Pitch

    data class Square(val extent: Point, val spacing: Point) : Pitch

    data class Polar(val radius: Int, val sweep: Angle, val ringSpacing: Int, val angleSpacing: Angle) : Pitch
}
