package dittotrace.board.fabrication

import dittotrace.board.BoardShape
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.GraphicForm
import dittotrace.board.view.TextForm
import dittotrace.drawing.FontSource
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.rotated
import dittotrace.gerber.ArcPlace
import dittotrace.gerber.GerberFormat
import dittotrace.gerber.GerberWriter
import dittotrace.gerber.ItemAttributes
import dittotrace.gerber.PlotTarget
import dittotrace.gerber.segment
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.syntax.formatPlaces

/** Drawings of the holes in each drill file over the outline of the board, with a sign for each tool and a list of them. */
internal fun drillMaps(desk: DrillDesk): List<ExportedFile> {
    val header = headerAttributes(desk.facts, desk.stamp, desk.origin) + listOf("TF.FileFunction,Drillmap", "TF.FilePolarity,Positive")
    val outline = desk.outline()
    return desk.wanted.map { set ->
        val writer = GerberWriter(GerberFormat(decimals = 5, hasNets = false), desk.origin)
        DrillMap(writer, outline).draw(set.tools)
        ExportedFile(desk.fileName(set.span, set.plating) + "-drl_map.gbr", writer.file(header, desk.stamp.remark()))
    }
}

/** The lines around the board. */
internal fun DrillDesk.outline(): List<DrawnItem> = buildList {
    facts.view.forEach { if (it is DrawnItem && (it.item as? BoardShape)?.layer == Layer.EDGE_CUTS) add(it) }
}

/** Draws holes with their signs over the [outline] of the board. */
internal class DrillMap(private val writer: PlotTarget, private val outline: List<DrawnItem>) {
    fun draw(tools: List<DrillTool>) {
        val shapes = ShapePlot(writer, PlotOptions().dashes, CURVE_ERROR)
        for (item in outline) (item.form as? GraphicForm)?.let { shapes.draw(it.graphic, ItemAttributes.NONE) }
        tools.forEachIndexed { sign, tool -> tool.holes.forEach { mark(it, sign) } }
        list(tools)
    }

    private fun mark(hole: Hole, sign: Int) {
        drawSign(hole.at, hole.diameter, sign)
        if (hole.isSlot) drawSlot(hole)
    }

    private fun drawSign(at: Point, diameter: Int, sign: Int) {
        val width = maxOf(diameter / PEN_SHARE, LEAST_PEN)
        val r = diameter / 2
        val parts = SIGNS.getOrElse(sign) { "O" }
        fun line(x: Int, y: Int) = writer.segment(Segment(at + Point(x, y), at - Point(x, y)), width)
        fun ring(corners: List<Point>) = writer.outline(Polyline(corners.map { at + it }, closed = true), width)
        val s = (r / SQUARE_SHARE).rounded()
        if ('/' in parts || 'X' in parts) line(-r, -r)
        if ('\\' in parts || 'X' in parts) line(r, -r)
        if ('|' in parts || '+' in parts) line(0, -r)
        if ('-' in parts || '+' in parts) line(-r, 0)
        if ('L' in parts) ring(listOf(Point(0, r), Point(r, 0), Point(0, -r), Point(-r, 0)))
        if ('S' in parts) ring(listOf(Point(s, s), Point(s, -s), Point(-s, -s), Point(-s, s)))
        if ('O' in parts) writer.circle(at, r * 2, width)
    }

    /** Draws the outline of a slot. */
    private fun drawSlot(hole: Hole) {
        val isWide = hole.size.x > hole.size.y
        val angle = if (isWide) hole.angle + Angle.QUARTER else hole.angle
        val radius = hole.diameter / 2
        val half = (maxOf(hole.size.x, hole.size.y) - hole.diameter) / 2
        fun corner(x: Int, y: Int) = Point(x, y).rotated(angle) + hole.at
        writer.segment(Segment(corner(-radius, -half), corner(-radius, half)), SLOT_PEN)
        writer.arc(ArcPlace(corner(0, half), radius.toDouble(), -angle, Angle.HALF), SLOT_PEN)
        writer.segment(Segment(corner(radius, half), corner(radius, -half)), SLOT_PEN)
        writer.arc(ArcPlace(corner(0, -half), radius.toDouble(), -angle, -Angle.HALF), SLOT_PEN)
    }

    /** Lists the tools below the board. */
    private fun list(tools: List<DrillTool>) {
        val box = outline.fold(Box.EMPTY) { all, item -> all.merged(item.box) }
        val x = (if (box.isEmpty) 0 else box.left) + SIGN_ROOM
        var step = TEXT_SIZE + TEXT_WIDTH
        var y = (if (box.isEmpty) 0 else box.bottom) + step
        write("Drill Map:", Point(x, y))
        tools.forEachIndexed { sign, tool ->
            y += step
            val size = minOf(tool.diameter, TEXT_SIZE)
            drawSign(Point((x - SIGN_ROOM - size / 2.0).rounded(), y + TEXT_SIZE), size, sign)
            write(describe(tool), Point(x, y + TEXT_SIZE))
            step = maxOf(((TEXT_SIZE + TEXT_WIDTH) * LINE_STEP).rounded(), size + NANOMETRES.toInt() + TEXT_WIDTH)
        }
    }

    private fun describe(tool: DrillTool): String {
        val size = "${formatPlaces(tool.diameter / NANOMETRES, 3)}mm / ${formatPlaces(tool.diameter * THOUSANDTH / MIL, 4)}\" "
        val more = when (tool.kind) {
            HoleKind.CASTELLATED -> ", castellated"
            HoleKind.PRESS_FIT -> ", press-fit"
            HoleKind.WIDENED_VIA, HoleKind.WIDENED_PAD -> ", backdrill stub " + stubs(tool)
            else -> ""
        } + if (tool.isMachined) ", post-machined" else ""
        val round = tool.holes.size - tool.slots
        val counts = listOf(round to "hole", tool.slots to "slot").filter { (count, _) -> count > 0 }
            .joinToString(" + ") { (count, word) -> if (count == 1) "1 $word" else "$count ${word}s" }
        return "$size($counts$more)" + if (tool.kind == HoleKind.MECHANICAL) " (not plated)" else ""
    }

    private fun stubs(tool: DrillTool): String =
        listOf(tool.depths.min(), tool.depths.max()).distinct().joinToString("-") { formatPlaces(it / NANOMETRES, places = 3) } + "mm"

    private fun write(text: String, at: Point) {
        val format = TextFormat(
            Point(TEXT_SIZE, TEXT_SIZE),
            thickness = TEXT_WIDTH,
            horizontal = HorizontalAlign.LEFT,
            vertical = VerticalAlign.CENTER,
            isMultiline = false,
        )
        (writer as? TextTarget)?.words(text, at, format)
        writer.strokes(TextForm(text, at, format, FontSource.NONE).glyphs.parts.map { (it as ThickSegment).segment }, TEXT_WIDTH)
    }

    internal companion object {
        private const val CURVE_ERROR = 5000
        private const val PEN_SHARE = 10
        private const val LEAST_PEN = 100_000
        private const val SLOT_PEN = 100_000
        private const val SQUARE_SHARE = 1.4142
        private const val TEXT_SIZE = 2_000_000
        private const val TEXT_WIDTH = 200_000
        private const val SIGN_ROOM = 2_000_000
        private const val LINE_STEP = 1.2
        private const val NANOMETRES = 1e6
        private const val THOUSANDTH = 0.001
        private const val MIL = 25_400.0

        /** The room that the list of [tools] takes below a board that fills [outline], at most. */
        fun listBox(outline: Box, tools: List<DrillTool>): Box {
            val left = if (outline.isEmpty) 0 else outline.left
            val top = if (outline.isEmpty) 0 else outline.bottom
            return Box(left, top, left + LIST_WIDTH, top + (tools.size + 2) * LIST_STEP)
        }

        private const val LIST_WIDTH = 90_000_000
        private const val LIST_STEP = 3_500_000

        /** The signs of the tools by their number: O is a circle, S a square and L a lozenge. */
        private val SIGNS = (
            "X O + S L XO X+ XS XL O+ OS OL +S +L SL " +
                "XO+ XOS XOL X+S X+L XSL O+S O+L +SL OSL+ XOSL XOS+ XOL+ XSL+ XOSL+ " +
                "O- O| O/ S- S| S/ L- L| L/ OS- OS| OS/ OL- OL| OL/ SL- SL| SL/ OSL- OSL| OSL/ " +
                "\\O \\S \\L \\OS \\OL \\SL \\OSL"
            ).split(' ')
    }
}
