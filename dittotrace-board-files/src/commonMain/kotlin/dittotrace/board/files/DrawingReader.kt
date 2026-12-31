package dittotrace.board.files

import dittotrace.barcode.Redundancy
import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.DrawnText
import dittotrace.board.LocalGrid
import dittotrace.board.Nets
import dittotrace.board.ReferencePoint
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.LineEnding
import dittotrace.drawing.LineStyle
import dittotrace.drawing.PictureDensity
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.length
import dittotrace.files.lineEnding
import dittotrace.files.lists
import dittotrace.files.onlyAngle
import dittotrace.files.onlyBase64
import dittotrace.files.onlyDouble
import dittotrace.files.onlyFlag
import dittotrace.files.onlyInt
import dittotrace.files.onlyLength
import dittotrace.files.onlyPoint
import dittotrace.files.onlyText
import dittotrace.files.parts
import dittotrace.files.point
import dittotrace.files.stroke
import dittotrace.files.unexpected
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.Polyline
import dittotrace.model.Bytes
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.syntax.Token

private enum class FigureKind { LINE, RECTANGLE, CIRCLE, ARC, POLYGON, BEZIER, ELLIPSE, ELLIPSE_ARC }

private val FIGURES = mapOf(
    Word.GR_LINE to FigureKind.LINE,
    Word.GR_VECTOR to FigureKind.LINE,
    Word.FP_LINE to FigureKind.LINE,
    Word.GR_RECT to FigureKind.RECTANGLE,
    Word.GR_BBOX to FigureKind.RECTANGLE,
    Word.FP_RECT to FigureKind.RECTANGLE,
    Word.GR_CIRCLE to FigureKind.CIRCLE,
    Word.FP_CIRCLE to FigureKind.CIRCLE,
    Word.GR_ARC to FigureKind.ARC,
    Word.FP_ARC to FigureKind.ARC,
    Word.GR_POLY to FigureKind.POLYGON,
    Word.FP_POLY to FigureKind.POLYGON,
    Word.GR_CURVE to FigureKind.BEZIER,
    Word.FP_CURVE to FigureKind.BEZIER,
    Word.GR_ELLIPSE to FigureKind.ELLIPSE,
    Word.FP_ELLIPSE to FigureKind.ELLIPSE,
    Word.GR_ELLIPSE_ARC to FigureKind.ELLIPSE_ARC,
    Word.FP_ELLIPSE_ARC to FigureKind.ELLIPSE_ARC,
)

internal fun isShape(word: Word): Boolean = word in FIGURES

private val FILLS = mapOf(
    Word.YES to Fill.Kind.OUTLINE,
    Word.SOLID to Fill.Kind.OUTLINE,
    Word.NONE to Fill.Kind.NONE,
    Word.NO to Fill.Kind.NONE,
    Word.HATCH to Fill.Kind.HATCH,
    Word.REVERSE_HATCH to Fill.Kind.REVERSE_HATCH,
    Word.CROSS_HATCH to Fill.Kind.CROSS_HATCH,
)

/** The width of lines whose file gives none, but for the edges of what is filled. */
private const val USUAL_LINE_WIDTH = 100_000

/** Reads a shape after the [word] for its kind. Rectangles keep the order of their corners only in a footprint. */
internal fun KicadReader.shape(word: Word, frame: ReadFrame, keepsCorners: Boolean = frame.footprint != null): BoardShape =
    ShapeReader(this, FIGURES.getValue(word), frame).read(keepsCorners)

private class ShapeReader(private val reader: KicadReader, private val kind: FigureKind, private val frame: ReadFrame) {
    private val head = ItemHead(reader)
    private var start = Point.ZERO
    private var mid: Point? = null
    private var end = Point.ZERO
    private var center = Point.ZERO
    private var angle: Angle? = null
    private var line = Polyline()
    private var controls = emptyList<Point>()
    private var radius = 0
    private var major = 0
    private var minor = 0
    private var rotation = Angle.ZERO
    private var startAngle = Angle.ZERO
    private var endAngle = Angle.ZERO
    private var stroke = Stroke(0, LineStyle.SOLID)
    private var fill: Fill.Kind? = null
    private var startEnding = LineEnding.NONE
    private var endEnding = LineEnding.NONE
    private var layer = Layer.FRONT_SILK
    private var hasMaskOpening = false
    private var maskMargin: Int? = null
    private var net = Nets.NONE

    fun read(keepsCorners: Boolean): BoardShape {
        reader.parts { if (!head.read(it) && !figurePart(it) && !lookPart(it)) reader.unexpected() }
        val figure = figure(keepsCorners)
        val kind = fill ?: usualFill(figure)
        if (stroke.width <= 0 && kind == Fill.Kind.NONE) stroke = stroke.copy(width = USUAL_LINE_WIDTH)
        val graphic = Graphic(figure, stroke.copy(width = maxOf(0, stroke.width)), Fill(kind), startEnding, endEnding)
        return BoardShape(head.id, graphic, layer, net, hasMaskOpening, maskMargin, head.isLocked, head.properties)
    }

    private fun figurePart(word: Word): Boolean {
        when (word) {
            Word.START -> start = reader.onlyPoint()
            Word.MID -> mid = reader.onlyPoint()
            Word.END -> end = reader.onlyPoint()
            Word.CENTER -> center = reader.onlyPoint()
            Word.ANGLE -> angle = reader.onlyAngle()
            Word.PTS -> if (kind == FigureKind.BEZIER) {
                controls = List(BEZIER_POINTS) { reader.xy() }
                reader.close()
            } else {
                line = reader.outline()
            }
            Word.RADIUS -> radius = reader.onlyLength()
            Word.MAJOR_RADIUS -> major = reader.onlyLength()
            Word.MINOR_RADIUS -> minor = reader.onlyLength()
            Word.ROTATION_ANGLE -> rotation = reader.onlyAngle()
            Word.START_ANGLE -> startAngle = reader.onlyAngle()
            Word.END_ANGLE -> endAngle = reader.onlyAngle()
            else -> return false
        }
        return true
    }

    private fun lookPart(word: Word): Boolean {
        when (word) {
            Word.LAYER -> layer = reader.onlyLayer(frame)
            Word.LAYERS -> {
                val layers = reader.onlyLayers(frame)
                layer = copperOf(layers) ?: layer
                hasMaskOpening = opensMask(layers)
            }
            Word.SOLDER_MASK_MARGIN -> maskMargin = reader.onlyLength()
            Word.WIDTH -> stroke = stroke.copy(width = reader.onlyLength())
            Word.STROKE -> stroke = reader.stroke(stroke)
            Word.FILL -> reader.parts {
                fill = FILLS[it] ?: reader.unexpected()
                if (reader.isList) reader.close()
            }
            Word.NET -> net = reader.onlyNet(frame)
            Word.STATUS -> reader.skip()
            Word.START_SHAPE -> startEnding = reader.lineEnding()
            Word.END_SHAPE -> endEnding = reader.lineEnding()
            else -> return false
        }
        return true
    }

    private fun figure(keepsCorners: Boolean): Figure = when (kind) {
        FigureKind.LINE -> Figure.Segment(start, end)
        FigureKind.RECTANGLE -> if (keepsCorners) {
            Figure.Rectangle(start, end, radius)
        } else {
            Figure.Rectangle(
                Point(minOf(start.x, end.x), minOf(start.y, end.y)),
                Point(maxOf(start.x, end.x), maxOf(start.y, end.y)),
                radius,
            )
        }
        FigureKind.CIRCLE -> Figure.Circle(center, end)
        FigureKind.ARC -> if (reader.version <= Versions.LAST_ARCS_BY_CENTER) {
            Figure.Arc.turning(start, end, angle ?: reader.fail("an arc has an angle"))
        } else {
            Figure.arcOrSegment(start, mid ?: reader.fail("an arc has a middle"), end)
        }
        FigureKind.POLYGON -> Figure.Polygon(line)
        FigureKind.BEZIER -> {
            if (controls.isEmpty()) reader.fail("a curve has points")
            val (first, firstControl, lastControl, last) = controls
            Figure.Bezier(first, firstControl, lastControl, last)
        }
        FigureKind.ELLIPSE -> Figure.Ellipse(center, major, minor, rotation)
        FigureKind.ELLIPSE_ARC -> Figure.Ellipse(center, major, minor, rotation, startAngle, endAngle)
    }

    private fun usualFill(figure: Figure) = when {
        stroke.width == 0 && (figure is Figure.Rectangle || figure is Figure.Circle) -> Fill.Kind.OUTLINE
        figure is Figure.Polygon && layer != Layer.EDGE_CUTS -> Fill.Kind.OUTLINE
        else -> Fill.Kind.NONE
    }

    private companion object {
        const val BEZIER_POINTS = 4
    }
}

/** The layer of what is on [layers], one of copper and that of the mask over it. */
internal fun copperOf(layers: LayerSet): Layer? = (layers - Layer.FRONT_MASK - Layer.BACK_MASK).firstOrNull()

internal fun opensMask(layers: LayerSet): Boolean = Layer.FRONT_MASK in layers || Layer.BACK_MASK in layers

/** The format of a text that a file does not have. */
internal val UNSAID_TEXT = TextFormat(Point(1_270_000, 1_270_000))

/** How texts are written whose file does not say so. */
internal val USUAL_TEXT = TextFormat(Point(1_000_000, 1_000_000), thickness = 150_000)

/** What the file says of a text after its kind and what it says. */
internal class TextParts(
    val head: ItemHead,
    var content: StyledText,
    var at: Point = Point.ZERO,
    var layer: Layer = Layer.FRONT_SILK,
    var isKnockout: Boolean = false,
    var isVisible: Boolean = true,
    /** Whether the file says that the text shows, or that it does not. */
    var isVisibilitySaid: Boolean = false,
    var drawn: DrawnText? = null,
) {
    fun text(): BoardText = BoardText(head.id, content, at, layer, isKnockout, drawn, head.isLocked, head.properties)
}

internal fun KicadReader.picture(frame: ReadFrame): BoardPicture {
    val head = ItemHead(this)
    var at = Point.ZERO
    var layer = Layer.FRONT_SILK
    var rotation = Angle.ZERO
    var opacity = 1.0
    var scale = 1.0
    var image = ByteArray(0)
    parts {
        when (it) {
            Word.AT -> at = onlyPoint()
            Word.LAYER -> layer = onlyLayer(frame)
            Word.ROTATE -> rotation = onlyAngle()
            Word.OPACITY -> opacity = onlyDouble()
            Word.SCALE -> scale = onlyDouble().takeIf { value -> value.isFinite() && value != 0.0 } ?: 1.0
            Word.DATA -> image = onlyBase64()
            else -> if (!head.read(it)) unexpected()
        }
    }
    if (version < Versions.PICTURE_DENSITY) scale *= PictureDensity.of(image).run { perInch.toDouble() / perInchOfWholePixels }
    return BoardPicture(
        head.id,
        frame.toFrame(at),
        Bytes(image),
        layer,
        scale,
        frame.toFrame(rotation),
        opacity,
        head.isLocked,
        head.properties,
    )
}

private val BARCODE_WORDS = BARCODE_KINDS.entries.associate { it.value to it.key } +
    mapOf("data_matrix" to Barcode.Kind.DATA_MATRIX, "qrcode" to Barcode.Kind.QR, "micro_qr" to Barcode.Kind.MICRO_QR)

internal fun KicadReader.barcode(frame: ReadFrame): Barcode {
    val head = ItemHead(this)
    var code = Barcode(head.id, Point.ZERO, Layer.FRONT_SILK, "")
    var at = Point.ZERO
    var angle = Angle.ZERO
    parts {
        when (it) {
            Word.AT -> {
                at = point()
                if (next() == Token.NUMBER) {
                    angle = Angle(currentDouble())
                    close()
                }
            }
            Word.LAYER -> code = code.copy(layer = onlyLayer(frame))
            Word.SIZE -> code = code.copy(size = onlyPoint())
            Word.TEXT -> code = code.copy(text = onlyText())
            Word.TEXT_HEIGHT -> code = code.copy(textHeight = onlyLength())
            Word.TYPE -> code = code.copy(kind = BARCODE_WORDS[onlyText()] ?: unexpected())
            Word.ECC_LEVEL -> {
                val level = onlyText().uppercase()
                code = code.copy(redundancy = Redundancy.entries.find { value -> value.name.take(1) == level } ?: unexpected())
            }
            Word.HIDE -> code = code.copy(showsText = !onlyFlag())
            Word.KNOCKOUT -> code = code.copy(isKnockout = onlyFlag())
            Word.MARGINS -> code = code.copy(margin = onlyPoint())
            else -> if (!head.read(it)) unexpected()
        }
    }
    return code.copy(
        id = head.id,
        at = frame.toFrame(at),
        angle = frame.toFrame(angle),
        isLocked = head.isLocked,
        properties = head.properties,
    )
}

internal fun KicadReader.referencePoint(frame: ReadFrame): ReferencePoint {
    val head = ItemHead(this)
    var point = ReferencePoint(head.id, Point.ZERO, Layer.FRONT_SILK)
    parts {
        when (it) {
            Word.AT -> point = point.copy(at = onlyPoint())
            Word.SIZE -> point = point.copy(size = onlyLength())
            Word.LAYER -> point = point.copy(layer = onlyLayer(frame))
            else -> if (!head.read(it)) unexpected()
        }
    }
    val at = if (version < Versions.OWN_FRAMES) frame.toFrame(point.at) else point.at
    return point.copy(id = head.id, at = at, isLocked = head.isLocked, properties = head.properties)
}

internal fun KicadReader.target(frame: ReadFrame): AlignmentTarget {
    val head = ItemHead(this)
    var target = AlignmentTarget(head.id, Point.ZERO, Layer.EDGE_CUTS)
    parts {
        when (it) {
            Word.X -> target = target.copy(isSlanted = true)
            Word.PLUS -> target = target.copy(isSlanted = false)
            Word.AT -> target = target.copy(at = onlyPoint())
            Word.SIZE -> target = target.copy(size = onlyLength())
            Word.WIDTH -> target = target.copy(width = onlyLength())
            Word.LAYER -> target = target.copy(layer = onlyLayer(frame))
            else -> if (!head.read(it)) unexpected()
        }
    }
    return target.copy(id = head.id, isLocked = head.isLocked, properties = head.properties)
}

internal fun KicadReader.localGrid(): LocalGrid {
    val head = ItemHead(this)
    var isPolar = false
    var grid = LocalGrid(head.id, Point.ZERO, LocalGrid.Square(Point.ZERO, Point.ZERO))
    var square = LocalGrid.Square(Point.ZERO, Point.ZERO)
    var polar = LocalGrid.Polar(0, Angle.ZERO, 0, Angle.ZERO)
    parts {
        when (it) {
            Word.XY -> isPolar = false
            Word.POLAR -> isPolar = true
            Word.AT -> grid = grid.copy(at = onlyPoint())
            Word.SPACING -> if (isPolar) {
                polar = polar.copy(ringSpacing = length(), angleSpacing = onlyAngle())
            } else {
                square = square.copy(spacing = onlyPoint())
            }
            Word.EXTENT -> if (isPolar) {
                polar = polar.copy(radius = length(), sweep = onlyAngle())
            } else {
                square = square.copy(extent = onlyPoint())
            }
            Word.ANGLE -> grid = grid.copy(rotation = onlyAngle())
            Word.PRIORITY -> grid = grid.copy(priority = onlyInt())
            Word.TICK_INTERVAL -> grid = grid.copy(tickInterval = onlyInt())
            Word.AFFECTS -> grid = affected(grid)
            else -> if (!head.read(it)) unexpected()
        }
    }
    return grid.copy(id = head.id, pitch = if (isPolar) polar else square, isLocked = head.isLocked, properties = head.properties)
}

private fun KicadReader.affected(plain: LocalGrid): LocalGrid {
    var grid = plain.copy(guidesCursor = false, guidesTracks = false, guidesFootprints = false)
    lists {
        grid = when (it) {
            Word.CURSOR -> grid.copy(guidesCursor = onlyFlag())
            Word.ROUTING -> grid.copy(guidesTracks = onlyFlag())
            Word.PLACEMENT -> grid.copy(guidesFootprints = onlyFlag())
            else -> unexpected()
        }
    }
    return grid
}

/** Reads what is drawn on a board or in a footprint, after the [word] for its kind; null where that is for something else. */
internal fun KicadReader.drawing(word: Word, frame: ReadFrame): BoardDrawing? = when (word) {
    Word.IMAGE -> picture(frame)
    Word.BARCODE -> barcode(frame)
    Word.TABLE -> table(frame)
    Word.DIMENSION -> dimension(frame)
    else -> if (isShape(word)) shape(word, frame) else null
}
