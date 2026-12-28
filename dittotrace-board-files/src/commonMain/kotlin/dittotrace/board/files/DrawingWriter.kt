package dittotrace.board.files

import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.DrawnText
import dittotrace.board.DrillMap
import dittotrace.board.DrillSpan
import dittotrace.board.GeneratedTable
import dittotrace.board.LocalGrid
import dittotrace.board.ReferencePoint
import dittotrace.board.TableBody
import dittotrace.board.TableUnit
import dittotrace.drawing.Color
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.StyledText
import dittotrace.files.KicadFormat
import dittotrace.files.effects
import dittotrace.files.flag
import dittotrace.files.id
import dittotrace.files.int
import dittotrace.files.lineEnding
import dittotrace.files.properties
import dittotrace.files.quotedBase64
import dittotrace.files.stroke
import dittotrace.files.text
import dittotrace.geometry.Angle
import dittotrace.geometry.normalized
import dittotrace.model.Layer
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.int
import dittotrace.syntax.list

internal fun SyntaxWriter.drawing(item: BoardDrawing, frame: WriteFrame) {
    when (item) {
        is BoardShape -> shape(item, frame)
        is BoardPicture -> picture(item, frame)
        is BoardText -> list("${frame.prefix}_text") {
            if (frame.footprint != null) word("user")
            string(item.content.text)
            textBody(item, frame)
        }
        is BoardTextBox -> list("${frame.prefix}_text_box") { textBox(item, frame) }
        is BoardTable -> list("table") {
            if (frame.format >= KicadFormat.KICAD_10) id(item.id)
            lockedFlag(item)
            layer(item.layer)
            table(item.body, frame)
            properties(item.properties)
        }
        is GeneratedTable -> generatedTable(item, frame)
        is DrillMap -> drillMap(item)
        is Barcode -> barcode(item, frame)
        is Dimension -> dimension(item, frame)
        is AlignmentTarget -> target(item)
        is LocalGrid -> localGrid(item)
    }
}

private fun SyntaxWriter.shape(item: BoardShape, frame: WriteFrame) {
    val name = when (val figure = item.figure) {
        is Figure.Segment -> "line"
        is Figure.Rectangle -> "rect"
        is Figure.Circle -> "circle"
        is Figure.Arc -> "arc"
        is Figure.Polygon -> "poly"
        is Figure.Bezier -> "curve"
        is Figure.Ellipse -> if (figure.isArc) "ellipse_arc" else "ellipse"
    }
    list("${frame.prefix}_$name") {
        figure(item.figure)
        stroke(item.graphic.stroke, PLACES)
        lineEnding("start_shape", item.graphic.startEnding, PLACES)
        lineEnding("end_shape", item.graphic.endEnding, PLACES)
        if (canBeFilled(item.figure)) fill(item.graphic.fill.kind)
        lockedFlag(item)
        val layers = item.layers
        if (layers.size > 1) layers(layers, frame) else layer(item.layer)
        maskMargin(item.maskMargin, item.hasMaskOpening, item.layer)
        if (frame.isOnNet(item.net)) text("net", frame.netName(item.net))
        ending(item)
    }
}

internal fun canBeFilled(figure: Figure): Boolean = when (figure) {
    is Figure.Polygon, is Figure.Rectangle, is Figure.Circle -> true
    is Figure.Ellipse -> !figure.isArc
    else -> false
}

private fun SyntaxWriter.fill(kind: Fill.Kind) = when (kind) {
    Fill.Kind.HATCH, Fill.Kind.REVERSE_HATCH, Fill.Kind.CROSS_HATCH -> word("fill", kind.name.lowercase())
    Fill.Kind.OUTLINE -> flag("fill", true)
    else -> flag("fill", false)
}

internal fun SyntaxWriter.maskMargin(margin: Int?, isOpen: Boolean, layer: Layer) {
    if (margin != null && isOpen && layer.isOuterCopper) lengths("solder_mask_margin", margin)
}

/** Writes what a figure is given by. */
internal fun SyntaxWriter.figure(figure: Figure) {
    when (figure) {
        is Figure.Segment -> {
            place("start", figure.start)
            place("end", figure.end)
        }
        is Figure.Rectangle -> {
            place("start", figure.start)
            place("end", figure.end)
            if (figure.cornerRadius > 0) lengths("radius", figure.cornerRadius)
        }
        is Figure.Circle -> {
            place("center", figure.center)
            place("end", figure.edge)
        }
        is Figure.Arc -> {
            place("start", figure.start)
            place("mid", figure.mid)
            place("end", figure.end)
        }
        is Figure.Polygon -> outline(figure.line)
        is Figure.Bezier -> list("pts") {
            for (p in listOf(figure.start, figure.startControl, figure.endControl, figure.end)) place("xy", p)
        }
        is Figure.Ellipse -> {
            place("center", figure.center)
            lengths("major_radius", figure.majorRadius)
            lengths("minor_radius", figure.minorRadius)
            angle("rotation_angle", figure.rotation)
            figure.startAngle?.let { angle("start_angle", it) }
            figure.endAngle?.let { angle("end_angle", it) }
        }
    }
}

/** Writes all of a text after the word for its kind, and after what it says. */
internal fun SyntaxWriter.textBody(item: BoardText, frame: WriteFrame, isVisible: Boolean = true) {
    val format = item.content.format
    lockedFlag(item)
    list("at") {
        point(item.at)
        tenDigits(frame.onBoard(format.angle).normalized().degrees)
    }
    if (frame.footprint != null && !format.isKeptUpright) flag("unlocked", true)
    layer(item.layer, item.isKnockout)
    if (!isVisible) flag("hide", true)
    id(item.id)
    effects(StyledText(item.content.text, format.copy(color = Color.UNSPECIFIED)), PLACES)
    if (item.drawn != null) drawnText(item.drawn!!)
    properties(item.properties)
}

private fun SyntaxWriter.drawnText(drawn: DrawnText) = list("render_cache") {
    string(drawn.text)
    tenDigits(drawn.angle.degrees)
    for (line in drawn.polygons) list("polygon") { outline(line) }
}

/** Writes a text box after the word for its kind; where it is a cell, the columns and rows it spans. */
private fun SyntaxWriter.textBox(item: BoardTextBox, frame: WriteFrame, span: Pair<Int, Int>? = null) {
    string(item.content.text)
    lockedFlag(item)
    when (val outline = item.outline) {
        is Figure.Rectangle -> {
            place("start", outline.start)
            place("end", outline.end)
        }
        else -> figure(outline)
    }
    lengths("margins", item.margins.left, item.margins.top, item.margins.right, item.margins.bottom)
    if (span != null) {
        list("span") {
            int(span.first)
            int(span.second)
        }
    }
    if (item.content.format.angle != Angle.ZERO) angle("angle", item.content.format.angle)
    layer(item.layer)
    id(item.id)
    effects(item.content, PLACES)
    if (span == null) {
        flag("border", item.hasBorder)
        stroke(item.border, PLACES)
    }
    if (frame.format >= (if (span == null) KicadFormat.KICAD_10 else KicadFormat.KICAD_11)) flag("knockout", item.isKnockout)
    if (item.drawn != null) drawnText(item.drawn!!)
    properties(item.properties)
}

private fun SyntaxWriter.table(body: TableBody, frame: WriteFrame) {
    int("column_count", body.columnCount)
    list("border") {
        flag("external", body.hasBorder)
        flag("header", body.hasHeaderLine)
        if (body.hasBorder || body.hasHeaderLine) stroke(body.border, PLACES)
    }
    list("separators") {
        flag("rows", body.hasRowLines)
        flag("cols", body.hasColumnLines)
        if (body.hasRowLines || body.hasColumnLines) stroke(body.separators, PLACES)
    }
    list("column_widths") { body.columnWidths.forEach { length(it) } }
    list("row_heights") { body.rowHeights.forEach { length(it) } }
    list("cells") {
        for (cell in body.cells) list("table_cell") { textBox(cell.box, frame, cell.columnSpan to cell.rowSpan) }
    }
}

private fun SyntaxWriter.generatedTable(item: GeneratedTable, frame: WriteFrame) {
    val source = item.source
    list(if (source is GeneratedTable.Holes) "drill_chart" else "stackup_table") {
        id(item.id)
        lockedFlag(item)
        layer(item.layer)
        if (item.unit != TableUnit.MILLIMETRE) word("units", TABLE_UNITS.getValue(item.unit))
        if (item.precision != GeneratedTable.DEFAULT_PRECISION) int("precision", item.precision)
        for (column in item.columns) {
            list("column") {
                word("id", column.kind.word)
                if (column.heading != column.kind.heading) text("name", column.heading)
                if (column.align != column.kind.align) word("justify", column.align.name.lowercase())
                if (column.width > 0) lengths("width", column.width)
                if (!column.isShown) flag("hide", true)
            }
        }
        if (item.rowKeys.isNotEmpty()) {
            list("row_keys") {
                for (row in item.rowKeys.keys.sorted()) {
                    list("key") {
                        int(row)
                        string(item.rowKeys.getValue(row))
                    }
                }
            }
        }
        if (source is GeneratedTable.Holes) holes(source)
        table(item.body, frame)
        properties(item.properties)
    }
}

internal val TABLE_UNITS = mapOf(TableUnit.MILLIMETRE to "mm", TableUnit.INCH to "in", TableUnit.MIL to "mils")

private fun SyntaxWriter.holes(source: GeneratedTable.Holes) {
    val filter = source.filter
    if (filter != GeneratedTable.Holes().filter) {
        list("filter") {
            flag("plated", filter.plated)
            flag("npth", filter.unplated)
            flag("vias", filter.vias)
            flag("slots", filter.slots)
            flag("backdrill", filter.backDrills)
            flag("castellated", filter.castellated)
        }
    }
    if (!source.hasTotals) flag("totals", false)
    if (source.markColumn < 0 || source.marks.isEmpty()) return
    list("row_shapes") {
        int("column", source.markColumn)
        for (row in source.marks.keys.sorted()) {
            list("shape") {
                int(row)
                int(source.marks.getValue(row))
            }
        }
    }
}

private fun SyntaxWriter.drillMap(item: DrillMap) = list("drill_map") {
    id(item.id)
    lockedFlag(item)
    layer(item.layer)
    place("offset", item.offset)
    lengths("size", item.markSize)
    list("span") { item.span?.let { drillSpan(it) } ?: word("all") }
    flag("outline_slots", item.outlinesSlots)
    flag("guide_cross", item.hasGuideCross)
    properties(item.properties)
}

private fun SyntaxWriter.drillSpan(span: DrillSpan) {
    string(span.first.fileName)
    string(span.last.fileName)
    if (span.isBackDrill) word("backdrill")
    if (span.isUnplated) word("npth")
}

private fun SyntaxWriter.picture(item: BoardPicture, frame: WriteFrame) = list("image") {
    place("at", frame.onBoard(item.at))
    layer(item.layer)
    val rotation = frame.onBoard(item.rotation)
    if (rotation != Angle.ZERO) angle("rotate", rotation)
    if (item.scale != 1.0) list("scale") { sixDigits(item.scale) }
    if (item.opacity < 1.0) list("opacity") { sixDigits(item.opacity) }
    lockedFlag(item)
    list("data") { quotedBase64(item.image.array) }
    ending(item)
}

internal val BARCODE_KINDS = mapOf(
    Barcode.Kind.CODE_39 to "code39",
    Barcode.Kind.CODE_128 to "code128",
    Barcode.Kind.DATA_MATRIX to "datamatrix",
    Barcode.Kind.QR to "qr",
    Barcode.Kind.MICRO_QR to "microqr",
)

private fun SyntaxWriter.barcode(item: Barcode, frame: WriteFrame) = list("barcode") {
    lockedFlag(item)
    list("at") {
        point(frame.onBoard(item.at))
        tenDigits(frame.onBoard(item.angle).degrees)
    }
    layer(item.layer)
    place("size", item.size)
    text("text", item.text)
    lengths("text_height", item.textHeight)
    word("type", BARCODE_KINDS.getValue(item.kind))
    if (item.kind == Barcode.Kind.QR || item.kind == Barcode.Kind.MICRO_QR) word("ecc_level", item.redundancy.name.take(1))
    flag("hide", !item.showsText)
    flag("knockout", item.isKnockout)
    if (item.margin.x != 0 || item.margin.y != 0) place("margins", item.margin)
    ending(item)
}

internal fun SyntaxWriter.referencePoint(item: ReferencePoint) = list("point") {
    place("at", item.at)
    lengths("size", item.size)
    layer(item.layer)
    ending(item)
}

private fun SyntaxWriter.target(item: AlignmentTarget) = list("target") {
    word(if (item.isSlanted) "x" else "plus")
    place("at", item.at)
    lengths("size", item.size)
    if (item.width != 0) lengths("width", item.width)
    layer(item.layer)
    ending(item)
}

private fun SyntaxWriter.localGrid(item: LocalGrid) = list("grid_item") {
    when (val pitch = item.pitch) {
        is LocalGrid.Square -> {
            word("xy")
            place("at", item.at)
            place("extent", pitch.extent)
            place("spacing", pitch.spacing)
        }
        is LocalGrid.Polar -> {
            word("polar")
            place("at", item.at)
            list("extent") {
                length(pitch.radius)
                tenDigits(pitch.sweep.degrees)
            }
            list("spacing") {
                length(pitch.ringSpacing)
                tenDigits(pitch.angleSpacing.degrees)
            }
        }
    }
    if (item.rotation != Angle.ZERO) angle("angle", item.rotation)
    int("priority", item.priority)
    if (item.tickInterval > 0) int("tick_interval", item.tickInterval)
    list("affects") {
        flag("cursor", item.guidesCursor)
        flag("routing", item.guidesTracks)
        flag("placement", item.guidesFootprints)
    }
    lockedFlag(item)
    ending(item)
}

private fun SyntaxWriter.dimension(item: Dimension, frame: WriteFrame) = list("dimension") {
    val kind = item.kind
    val straight = kind as? Dimension.Straight
    val word = when (kind) {
        is Dimension.Orthogonal -> "orthogonal"
        is Dimension.Aligned -> "aligned"
        is Dimension.Leader -> "leader"
        is Dimension.Center -> "center"
        is Dimension.Radial -> "radial"
    }
    word("type", word)
    lockedFlag(item)
    layer(item.layer)
    id(item.id)
    list("pts") {
        place("xy", frame.onBoard(item.start))
        place("xy", frame.onBoard(item.end))
    }
    if (straight != null) lengths("height", straight.height)
    if (kind is Dimension.Radial) lengths("leader_length", kind.leaderLength)
    if (kind is Dimension.Orthogonal) int("orientation", if (kind.isVertical) 1 else 0)
    if (kind != Dimension.Center) dimensionValue(item.value)
    list("style") {
        lengths("thickness", item.lines.width)
        lengths("arrow_length", item.lines.arrowLength)
        int("text_position_mode", item.lines.textPlace.ordinal)
        if (straight != null) {
            word("arrow_direction", if (straight.arrowsPointOut) "outward" else "inward")
            lengths("extension_height", straight.extensionHeight)
        }
        if (kind is Dimension.Leader) int("text_frame", kind.frame.ordinal)
        lengths("extension_offset", item.lines.extensionOffset)
        if (item.lines.keepsTextAligned) flag("keep_text_aligned", true)
    }
    if (kind != Dimension.Center) {
        val text = item.text
        val angle = frame.onBoard(text.content.format.angle)
        val content = text.content.copy(format = text.content.format.copy(angle = angle))
        list("gr_text") {
            string(content.text)
            val whole = text.copy(
                id = item.id,
                content = content,
                at = frame.onBoard(text.at),
                isLocked = item.isLocked,
                properties = item.properties,
            )
            textBody(whole, WriteFrame(null))
        }
    }
    properties(item.properties)
}

private fun SyntaxWriter.dimensionValue(value: Dimension.ValueStyle) = list("format") {
    text("prefix", value.prefix)
    text("suffix", value.suffix)
    int("units", value.unit.ordinal)
    int("units_format", value.unitStyle.ordinal)
    int("precision", value.precision.ordinal)
    value.override?.let { text("override_value", it) }
    if (value.dropsZeros) flag("suppress_zeroes", true)
}
