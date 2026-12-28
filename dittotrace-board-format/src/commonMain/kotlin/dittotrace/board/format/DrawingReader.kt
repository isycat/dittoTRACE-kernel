package dittotrace.board.format

import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardItem
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.DrillMap
import dittotrace.board.DrillSpan
import dittotrace.board.LocalGrid
import dittotrace.board.Nets
import dittotrace.board.ReferencePoint
import dittotrace.drawing.Figure
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.format.Entries
import dittotrace.drawing.format.FigureKind
import dittotrace.drawing.format.FileShelf
import dittotrace.drawing.format.GivenIds
import dittotrace.drawing.format.IdMixer
import dittotrace.drawing.format.ItemForm
import dittotrace.drawing.format.LINE
import dittotrace.drawing.format.OUTLINE
import dittotrace.drawing.format.only
import dittotrace.drawing.format.outline
import dittotrace.drawing.format.values
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.yaml.LayerWords
import dittotrace.yaml.LineReader
import dittotrace.yaml.LineSlot
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlNode
import dittotrace.yaml.read

/** Reads what is drawn on a board. Pictures are on the shelf [files]. */
internal class DrawingReader(private val nets: Nets.Editor, private val ids: GivenIds, private val files: FileShelf) {
    /** The drawings in the order of the file. */
    val drawings = ArrayList<BoardDrawing>()
    val points = ArrayList<ReferencePoint>()

    fun read(node: YamlNode) = node.entries { key, items ->
        val layer = LayerWords.find(key) ?: items.fail("'$key' is no layer")
        items.items { item ->
            val read = Item(item, layer).read()
            if (read is ReferencePoint) points += read else drawings += read as BoardDrawing
        }
    }

    fun readGrids(node: YamlNode) = node.items { drawings += Item(it, Layer.UNDEFINED).readGrid() }

    /** One item that is only a line, or that has entries. */
    private inner class Item(private val node: YamlNode, private val layer: Layer) {
        private val entries = if (node.hasEntries) Entries(node) else null
        private val notes = entries?.notes().orEmpty()

        private fun line(): LineReader = (entries?.need(LINE) ?: node).line()

        fun read(): BoardItem {
            val item = when {
                entries == null || LINE in entries -> ofLine()
                else -> ofEntries(entries)
            }
            entries?.finish()
            return item
        }

        private fun ofEntries(entries: Entries): BoardItem = when {
            "text" in entries -> text(entries, entries.need("text").text())
            "text box" in entries -> box(entries, entries.need("text box").text())
            "picture" in entries -> picture(entries, entries.need("picture"))
            "barcode" in entries -> barcode(entries, entries.need("barcode").text())
            "table" in entries -> table(entries, entries.need("table"))
            else -> node.fail("It should say here what is drawn: a line, a text, a text box, a picture, a barcode or a table")
        }

        private fun table(entries: Entries, kind: YamlNode): BoardItem {
            val read = TableReader(entries, layer).read(kind.text()) ?: kind.fail("There is no such table")
            val id = read.values[TableForm.id] ?: read.table.contentId(IdMixer.Kind.DRAWING)
            return read.table.renewed(ids.unique(id), TableForm.isLocked in read.values, notes)
        }

        private fun <T : BoardItem> T.identified(values: LineValues, form: ItemForm, set: T.(Uuid) -> T): T =
            set(ids.unique(values[form.id] ?: contentId(IdMixer.Kind.DRAWING)))

        private fun ofLine(): BoardItem {
            val line = line()
            for ((kind, form) in ShapeForm.ALL) if (line.startsWith(form.start)) return shape(kind, form, line)
            for ((kind, form) in DimensionForm.ALL) if (line.startsWith(form.start)) return dimension(kind, form, line)
            return when {
                line.startsWith(TargetForm.start) -> target(line.all(TargetForm))
                line.startsWith(PointForm.start) -> point(line.all(PointForm))
                line.startsWith(DrillMapForm.start) -> drillMap(line.all(DrillMapForm))
                else -> line.fail("'${line.word()}' is nothing that can be drawn")
            }
        }

        private fun LineReader.all(form: ItemForm): LineValues = read(LineValues(form)).also { finish() }

        private fun shape(kind: FigureKind, form: ShapeForm, line: LineReader): BoardShape {
            val values = line.all(form)
            val outline = if (kind.hasOutline) entries?.take(OUTLINE)?.outline(kind == FigureKind.POLYGON) else null
            if (kind.hasOutline && outline == null) node.fail("There should be an outline beside the line of a ${kind.word}")
            val net = entries?.text("net").orEmpty()
            return BoardShape(
                Uuid.NIL,
                form.graphic.get(values, form.figure.get(values, outline)),
                layer,
                if (net.isEmpty()) Nets.NONE else nets.named(net),
                form.hasMaskOpening in values,
                values[form.maskMargin],
                form.isLocked in values,
                notes,
            ).identified(values, form) { copy(id = it) }
        }

        private fun text(entries: Entries, text: String): BoardText {
            val values = entries.need("at").values(LineValues(BoardTextForm))
            return values.text(BoardTextForm, Uuid.NIL, entries.textContent(text), notes, layer)
                .identified(values, BoardTextForm) { copy(id = it) }
        }

        private fun box(entries: Entries, text: String): BoardTextBox {
            val outline = entries.boxOutline() ?: node.fail("A text box needs a 'box:' with two corners")
            val values = entries.values("look", LineValues(BoxForm))
            return values.box(entries.textContent(text), outline, layer).copy(isLocked = BoxForm.isLocked in values, properties = notes)
                .identified(values, BoxForm) { copy(id = it) }
        }

        private fun picture(entries: Entries, name: YamlNode): BoardPicture {
            val image = files.find(name.text()) ?: name.fail("There is no file '${name.text()}' in this project")
            val form = PictureForm
            val values = entries.need("at").values(LineValues(form))
            return BoardPicture(
                Uuid.NIL,
                checkNotNull(values[form.at]),
                image,
                layer,
                values[form.scale] ?: 1.0,
                values[form.rotation] ?: Angle.ZERO,
                values[form.opacity] ?: 1.0,
                form.isLocked in values,
                notes,
            ).identified(values, form) { copy(id = it) }
        }

        private fun barcode(entries: Entries, text: String): Barcode {
            val form = BarcodeForm
            val values = entries.need("at").values(LineValues(form))
            val usual = Barcode(Uuid.NIL, checkNotNull(values[form.at]), layer, text)
            return usual.copy(
                kind = values[form.kind] ?: usual.kind,
                angle = values[form.angle] ?: usual.angle,
                size = checkNotNull(values[form.size]),
                textHeight = values[form.textHeight] ?: usual.textHeight,
                redundancy = values[form.redundancy] ?: usual.redundancy,
                showsText = form.hasNoText !in values,
                isKnockout = form.isKnockout in values,
                margin = values[form.margin] ?: usual.margin,
                isLocked = form.isLocked in values,
                properties = notes,
            ).identified(values, form) { copy(id = it) }
        }

        private fun dimension(usual: Dimension.Kind, form: DimensionForm, line: LineReader): Dimension {
            val values = line.all(form)
            val lines = Dimension.LineStyle()
            val value = Dimension.ValueStyle()
            val plain = Dimension(
                Uuid.NIL,
                form.kind(usual, values),
                checkNotNull(values[form.from]),
                checkNotNull(values[form.to]),
                BoardText(Uuid.NIL, StyledText("", USUAL_TEXT), Point.ZERO, layer),
                Dimension.ValueStyle(
                    entries?.text("before").orEmpty(),
                    entries?.text("after").orEmpty(),
                    values[form.unit] ?: value.unit,
                    values[form.unitStyle] ?: value.unitStyle,
                    values[form.precision] ?: value.precision,
                    entries?.take("instead")?.text(),
                    form.dropsZeros in values,
                ),
                Dimension.LineStyle(
                    values[form.width] ?: lines.width,
                    values[form.arrowLength] ?: lines.arrowLength,
                    values[form.extensionOffset] ?: lines.extensionOffset,
                    values[form.textPlace] ?: lines.textPlace,
                    form.isTextTurnedFreely !in values,
                ),
                form.isLocked in values,
                notes,
            ).identified(values, form) { copy(id = it) }
            val place = entries?.take("at")?.values(LineValues(BoardTextForm)) ?: return plain.copy(text = plain.text.copy(id = plain.id))
            val text = place.text(BoardTextForm, plain.id, entries.textContent(entries.text("text")), notes, layer)
            return plain.copy(text = text.copy(isLocked = plain.isLocked))
        }

        private fun target(values: LineValues): AlignmentTarget {
            val usual = AlignmentTarget(Uuid.NIL, checkNotNull(values[TargetForm.at]), layer)
            return usual.copy(
                size = values[TargetForm.size] ?: usual.size,
                width = values[TargetForm.width] ?: usual.width,
                isSlanted = TargetForm.isSlanted in values,
                isLocked = TargetForm.isLocked in values,
                properties = notes,
            ).identified(values, TargetForm) { copy(id = it) }
        }

        private fun point(values: LineValues): ReferencePoint {
            val usual = ReferencePoint(Uuid.NIL, checkNotNull(values[PointForm.at]), layer)
            return usual.copy(size = values[PointForm.size] ?: usual.size, isLocked = PointForm.isLocked in values, properties = notes)
                .identified(values, PointForm) { copy(id = it) }
        }

        private fun drillMap(values: LineValues): DrillMap {
            val form = DrillMapForm
            val usual = DrillMap(Uuid.NIL, layer, checkNotNull(values[form.offset]))
            return usual.copy(
                markSize = values[form.markSize] ?: usual.markSize,
                span = values[form.span]?.let { DrillSpan(it.first, it.second, form.isBackDrill in values, form.isUnplated in values) },
                outlinesSlots = form.hidesSlots !in values,
                hasGuideCross = form.hasGuideCross in values,
                isLocked = form.isLocked in values,
                properties = notes,
            ).identified(values, form) { copy(id = it) }
        }

        fun readGrid(): LocalGrid {
            val line = line()
            val form = if (line.startsWith(GridForm.Polar.start)) GridForm.Polar else GridForm.Square
            val values = line.all(form)
            entries?.finish()
            return LocalGrid(
                Uuid.NIL,
                checkNotNull(values[form.at]),
                pitch(form, values),
                values[form.rotation] ?: Angle.ZERO,
                values[form.priority] ?: 0,
                values[form.tickInterval] ?: 0,
                form.leavesCursor !in values,
                form.leavesTracks !in values,
                form.leavesFootprints !in values,
                form.isLocked in values,
                notes,
            ).identified(values, form) { copy(id = it) }
        }
    }
}

private fun pitch(form: GridForm, values: LineValues): LocalGrid.Pitch = when (form) {
    GridForm.Square -> LocalGrid.Square(checkNotNull(values[GridForm.Square.extent]), checkNotNull(values[GridForm.Square.spacing]))
    GridForm.Polar -> LocalGrid.Polar(
        checkNotNull(values[GridForm.Polar.radius]),
        checkNotNull(values[GridForm.Polar.sweep]),
        checkNotNull(values[GridForm.Polar.ringSpacing]),
        checkNotNull(values[GridForm.Polar.angleSpacing]),
    )
}

/** The kind that [values] say, as [usual] where they say nothing. */
private fun DimensionForm.kind(usual: Dimension.Kind, values: LineValues): Dimension.Kind {
    fun <T : Any> said(slot: LineSlot<T>?): T? = slot?.let(values::get)
    val height = said(height) ?: 0
    val arrowsPointOut = said(arrowsPointIn) == null
    return when (usual) {
        is Dimension.Aligned -> Dimension.Aligned(height, said(extensionHeight) ?: usual.extensionHeight, arrowsPointOut)
        is Dimension.Orthogonal ->
            Dimension.Orthogonal(height, said(isVertical) != null, said(extensionHeight) ?: usual.extensionHeight, arrowsPointOut)
        is Dimension.Radial -> Dimension.Radial(said(leaderLength) ?: usual.leaderLength)
        is Dimension.Leader -> Dimension.Leader(said(frame) ?: usual.frame)
        Dimension.Center -> Dimension.Center
    }
}

/** The [text] with the font and the link beside it. */
internal fun Entries.textContent(text: String): TextContent = TextContent(text, take("font")?.text(), text("link"))

/** Where a box of text is; null where nothing says so. */
internal fun Entries.boxOutline(): Figure? = take("box")?.only { Figure.Rectangle(point(), point()) as Figure }
    ?: take(OUTLINE)?.let { Figure.Polygon(it.outline()) }

/** The box with [content] that looks as these values say, for a text that is by itself on [usualLayer]. It has no id yet. */
internal fun LineValues.box(content: TextContent, outline: Figure, usualLayer: Layer, angle: Angle = Angle.ZERO): BoardTextBox {
    val format: TextFormat = BoxForm.look.format(this, content.face)
    return BoardTextBox(
        Uuid.NIL,
        StyledText(content.text, if (angle == Angle.ZERO) format else format.copy(angle = format.angle + angle), content.link),
        outline,
        BoxForm.margins.get(this),
        this[BoxForm.layer] ?: usualLayer,
        BoxForm.hasNoBorder !in this,
        BoxForm.border.get(this),
        BoxForm.isKnockout in this,
    )
}
