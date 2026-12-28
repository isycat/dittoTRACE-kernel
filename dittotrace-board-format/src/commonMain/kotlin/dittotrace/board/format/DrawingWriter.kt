package dittotrace.board.format

import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.Board
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardItem
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.DrillMap
import dittotrace.board.GeneratedTable
import dittotrace.board.LayerItem
import dittotrace.board.LocalGrid
import dittotrace.board.Nets
import dittotrace.board.ReferencePoint
import dittotrace.drawing.Figure
import dittotrace.drawing.StyledText
import dittotrace.drawing.format.FigureKind
import dittotrace.drawing.format.FileShelf
import dittotrace.drawing.format.LINE
import dittotrace.drawing.format.OUTLINE
import dittotrace.drawing.format.lineItem
import dittotrace.drawing.format.notes
import dittotrace.drawing.format.outline
import dittotrace.drawing.format.written
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.stackOrder
import dittotrace.yaml.LayerWords
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.cleaned
import dittotrace.yaml.write

/** Writes what is drawn on a board, each below its layer. The ids of what is [named] elsewhere are written with it. */
internal class DrawingWriter(private val board: Board, private val named: Set<Uuid>, private val files: FileShelf) {
    private val shapes = ShapeForm.ALL.mapValues { LineValues(it.value) }
    private val tables = TableWriter(named)

    /** The drawings in the order of the file. */
    val drawings: List<BoardDrawing> by lazy {
        val byLayer = FileOrder.drawings(board, files).sorted(board.all<BoardDrawing>()).groupBy { it.ownLayer }
        LayerSet.of(byLayer.keys - Layer.UNDEFINED).stackOrder().flatMap(byLayer::getValue) + byLayer[Layer.UNDEFINED].orEmpty()
    }

    fun write(writer: YamlWriter) {
        val byLayer = drawings.groupBy { it.ownLayer }
        val points = FileOrder.points.sorted(board.all<ReferencePoint>()).groupBy { it.layer }
        writer.section("drawings") {
            for (layer in LayerSet.of(byLayer.keys + points.keys - Layer.UNDEFINED).stackOrder()) {
                section(LayerWords.of(layer)) {
                    for (item in byLayer[layer].orEmpty()) drawing(item)
                    for (point in points[layer].orEmpty()) point(point)
                }
            }
        }
        writer.section("grids") { for (item in byLayer[Layer.UNDEFINED].orEmpty()) drawing(item) }
    }

    fun YamlWriter.drawing(item: BoardDrawing) {
        when (item) {
            is BoardShape -> shape(item)
            is BoardText -> item { text(item) }
            is BoardTextBox -> item { box(item) }
            is BoardTable -> item { tables.write(this, item) }
            is GeneratedTable -> item { tables.write(this, item) }
            is BoardPicture -> item { picture(item) }
            is Barcode -> item { barcode(item) }
            is Dimension -> item { dimension(item) }
            is AlignmentTarget -> target(item)
            is DrillMap -> drillMap(item)
            is LocalGrid -> grid(item)
        }
    }

    private fun YamlWriter.line(item: BoardItem, form: ItemForm, set: LineValues.() -> Unit) {
        val values = valuesOf(item, form, named).apply(set)
        lineItem(item.properties.isNotEmpty(), { write(values) }) { notes(item.properties) }
    }

    private fun YamlWriter.shape(item: BoardShape) {
        val kind = FigureKind.of(item.figure)
        val form = ShapeForm.ALL.getValue(kind)
        val values = shapes.getValue(kind).clear()
        values.end(item, form, named)
        form.figure.set(values, item.figure)
        form.graphic.set(values, item.graphic)
        values.say(form.hasMaskOpening, item.hasMaskOpening)
        values[form.maskMargin] = item.maskMargin
        val outline = (item.figure as? Figure.Polygon)?.line
        lineItem(outline != null || item.net != Nets.NONE || item.properties.isNotEmpty(), { write(values) }) {
            if (item.net != Nets.NONE) text("net", board.nets.name(item.net))
            if (outline != null) outline(OUTLINE, outline)
            notes(item.properties)
        }
    }

    private fun YamlWriter.text(item: BoardText) {
        text("text", item.content.text)
        val values = LineValues(BoardTextForm)
        values.set(BoardTextForm, item, item.id.takeIf { it in named }, item.layer)
        line("at") { write(values) }
        face(item.content)
        notes(item.properties)
    }

    private fun YamlWriter.box(item: BoardTextBox) {
        text("text box", item.content.text)
        boxOutline(item.outline)
        val values = LineValues(BoxForm)
        values.set(item, item.layer, named)
        written("look", values)
        face(item.content)
        notes(item.properties)
    }

    private fun YamlWriter.picture(item: BoardPicture) {
        text("picture", files.nameOf(item.image))
        val values = valuesOf(item, PictureForm, named)
        values[PictureForm.at] = item.at
        values.say(PictureForm.scale, item.scale, 1.0)
        values.say(PictureForm.rotation, item.rotation.cleaned(), Angle.ZERO)
        values.say(PictureForm.opacity, item.opacity, 1.0)
        line("at") { write(values) }
        notes(item.properties)
    }

    private fun YamlWriter.barcode(item: Barcode) {
        text("barcode", item.text)
        val usual = Barcode(Uuid.NIL, Point.ZERO, item.layer, "")
        val form = BarcodeForm
        val values = valuesOf(item, form, named)
        values[form.at] = item.at
        values[form.size] = item.size
        values.say(form.kind, item.kind, usual.kind)
        values.say(form.angle, item.angle.cleaned(), Angle.ZERO)
        values.say(form.textHeight, item.textHeight, usual.textHeight)
        values.say(form.redundancy, item.redundancy, usual.redundancy)
        values.say(form.hasNoText, !item.showsText)
        values.say(form.isKnockout, item.isKnockout)
        values.say(form.margin, item.margin, Point.ZERO)
        line("at") { write(values) }
        notes(item.properties)
    }

    private fun YamlWriter.dimension(item: Dimension) {
        line(LINE) { write(valuesOf(item, named)) }
        if (item.kind != Dimension.Center) {
            text("text", item.text.content.text)
            val values = LineValues(BoardTextForm)
            values.set(BoardTextForm, item.text.copy(isLocked = false), null, item.layer)
            line("at") { write(values) }
            face(item.text.content)
            val value = item.value
            if (value.prefix.isNotEmpty()) text("before", value.prefix)
            if (value.suffix.isNotEmpty()) text("after", value.suffix)
            value.override?.let { text("instead", it) }
        }
        notes(item.properties)
    }

    private fun YamlWriter.target(item: AlignmentTarget) = line(item, TargetForm) {
        val usual = AlignmentTarget(Uuid.NIL, Point.ZERO, item.layer)
        this[TargetForm.at] = item.at
        say(TargetForm.size, item.size, usual.size)
        say(TargetForm.width, item.width, usual.width)
        say(TargetForm.isSlanted, item.isSlanted)
    }

    private fun YamlWriter.point(item: ReferencePoint) = line(item, PointForm) {
        this[PointForm.at] = item.at
        say(PointForm.size, item.size, ReferencePoint(Uuid.NIL, Point.ZERO, item.layer).size)
    }

    private fun YamlWriter.drillMap(item: DrillMap) = line(item, DrillMapForm) {
        this[DrillMapForm.offset] = item.offset
        say(DrillMapForm.markSize, item.markSize, DrillMap(Uuid.NIL, item.layer).markSize)
        this[DrillMapForm.span] = item.span?.let { it.first to it.last }
        say(DrillMapForm.isBackDrill, item.span?.isBackDrill == true)
        say(DrillMapForm.isUnplated, item.span?.isUnplated == true)
        say(DrillMapForm.hidesSlots, !item.outlinesSlots)
        say(DrillMapForm.hasGuideCross, item.hasGuideCross)
    }

    private fun YamlWriter.grid(item: LocalGrid) {
        val pitch = item.pitch
        val form = if (pitch is LocalGrid.Square) GridForm.Square else GridForm.Polar
        line(item, form) {
            this[form.at] = item.at
            when (pitch) {
                is LocalGrid.Square -> {
                    this[GridForm.Square.extent] = pitch.extent
                    this[GridForm.Square.spacing] = pitch.spacing
                }
                is LocalGrid.Polar -> {
                    this[GridForm.Polar.radius] = pitch.radius
                    this[GridForm.Polar.sweep] = pitch.sweep
                    this[GridForm.Polar.ringSpacing] = pitch.ringSpacing
                    this[GridForm.Polar.angleSpacing] = pitch.angleSpacing
                }
            }
            say(form.rotation, item.rotation.cleaned(), Angle.ZERO)
            say(form.priority, item.priority, 0)
            say(form.tickInterval, item.tickInterval, 0)
            say(form.leavesCursor, !item.guidesCursor)
            say(form.leavesTracks, !item.guidesTracks)
            say(form.leavesFootprints, !item.guidesFootprints)
        }
    }
}

/** The layer that a drawing is listed under. */
private val BoardDrawing.ownLayer: Layer get() = (this as? LayerItem)?.layer ?: Layer.UNDEFINED

/** Values of a [form] that say of [item] whether it is locked, and its id where it is [named]. */
internal fun valuesOf(item: BoardItem, form: ItemForm, named: Set<Uuid>): LineValues = LineValues(form).also { it.end(item, form, named) }

private fun LineValues.end(item: BoardItem, form: ItemForm, named: Set<Uuid>) {
    say(form.isLocked, item.isLocked)
    this[form.id] = item.id.takeIf { it in named }
}

private fun valuesOf(item: Dimension, named: Set<Uuid>): LineValues {
    val (usual, form) = DimensionForm.ALL.entries.first { it.key::class == item.kind::class }
    val values = valuesOf(item, form, named)
    values[form.from] = item.start
    values[form.to] = item.end
    val kind = item.kind
    if (kind is Dimension.Straight && usual is Dimension.Straight) {
        form.height?.let { values.say(it, kind.height, 0) }
        form.extensionHeight?.let { values.say(it, kind.extensionHeight, usual.extensionHeight) }
        form.arrowsPointIn?.let { values.say(it, !kind.arrowsPointOut) }
    }
    form.isVertical?.let { values.say(it, (kind as Dimension.Orthogonal).isVertical) }
    form.leaderLength?.let { values.say(it, (kind as Dimension.Radial).leaderLength, (usual as Dimension.Radial).leaderLength) }
    form.frame?.let { values.say(it, (kind as Dimension.Leader).frame, Dimension.Leader.Frame.NONE) }
    val lines = Dimension.LineStyle()
    values.say(form.width, item.lines.width, lines.width)
    values.say(form.arrowLength, item.lines.arrowLength, lines.arrowLength)
    values.say(form.extensionOffset, item.lines.extensionOffset, lines.extensionOffset)
    values.say(form.textPlace, item.lines.textPlace, lines.textPlace)
    values.say(form.isTextTurnedFreely, !item.lines.keepsTextAligned)
    if (kind == Dimension.Center) return values
    val value = Dimension.ValueStyle()
    values.say(form.unit, item.value.unit, value.unit)
    values.say(form.unitStyle, item.value.unitStyle, value.unitStyle)
    values.say(form.precision, item.value.precision, value.precision)
    values.say(form.dropsZeros, item.value.dropsZeros)
    return values
}

/** Writes the font and the link of a text. */
internal fun YamlWriter.face(content: StyledText) {
    content.format.face?.let { text("font", it) }
    if (content.link.isNotEmpty()) text("link", content.link)
}

/** Writes where a box of text is: two corners, or an outline where it is no upright rectangle. */
internal fun YamlWriter.boxOutline(figure: Figure) = when (figure) {
    is Figure.Rectangle -> line("box") { point(figure.start).point(figure.end) }
    is Figure.Polygon -> outline(OUTLINE, figure.line)
    else -> outline(OUTLINE, Polyline(closed = true))
}

/** Says how the text of [box] looks, but for its font, where it is by itself on [usualLayer]. */
internal fun LineValues.set(box: BoardTextBox, usualLayer: Layer, named: Set<Uuid>) {
    clear()
    end(box, BoxForm, named)
    BoxForm.look.set(this, box.content.format)
    val margins = box.margins
    if (margins.top == margins.left && margins.right == margins.left && margins.bottom == margins.left) {
        this[BoxForm.margin] = margins.left
    } else {
        this[BoxForm.margins] = margins.left to margins.top to (margins.right to margins.bottom)
    }
    say(BoxForm.layer, box.layer, usualLayer)
    say(BoxForm.hasNoBorder, !box.hasBorder)
    BoxForm.border.set(this, box.border)
    say(BoxForm.isKnockout, box.isKnockout)
}
