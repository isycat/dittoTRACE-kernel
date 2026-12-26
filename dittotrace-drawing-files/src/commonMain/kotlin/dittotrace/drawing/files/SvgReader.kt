package dittotrace.drawing.files

import dittotrace.geometry.RealPoint
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.tan

/**
 * Reads the paths and shapes of an SVG file, as large as the file says they are printed. Texts have to be made into paths before. One
 * that makes no sense throws an [IllegalArgumentException].
 */
fun readSvg(text: String, use: DrawingUse = DrawingUse()): ReadDrawing {
    val root = parseXml(text)
    require(root.name == "svg") { "It is not an SVG file." }
    val maker = ShapeMaker(use)
    SvgReader(maker, root).read(use.unit * MM_PER_INCH / UNITS_PER_INCH)
    return maker.drawing()
}

private class SvgReader(private val maker: ShapeMaker, private val root: XmlElement) {
    private val sheet = SvgSheet(root)
    private val byId = root.all().filter { "id" in it.attributes }.associateBy { it.attributes.getValue("id") }
    private var depth = 0

    fun read(unit: Double) = children(root, Placing.scale(unit, unit).after(placing(root)), style(root, SvgStyle()))

    /** What shows the part of the drawing that [element] names in the room it has. */
    private fun placing(element: XmlElement): Placing {
        val view =
            element.attributes["viewBox"]?.let { NumberReader(it).all() }?.takeIf { it.size == VIEW && it[2] > 0 && it[VIEW - 1] > 0 }
                ?: return Placing()
        val across = element.length("width")?.let { it / view[2] }
        val down = element.length("height")?.let { it / view[VIEW - 1] }
        val scale = if (across != null && down != null) min(across, down) else across ?: down ?: 1.0
        return Placing.scale(scale, scale).after(Placing.move(-view[0], -view[1]))
    }

    private fun XmlElement.length(name: String): Double? = attributes[name]?.let(::svgLength)

    private fun XmlElement.number(name: String): Double = length(name) ?: 0.0

    private fun style(element: XmlElement, around: SvgStyle): SvgStyle {
        val style = around.with(sheet.of(element))
        val isLayer = element.name == "g" && element !== root
        val name = element.attributes["label"] ?: element.attributes["id"]
        return if (isLayer && name != null) style.copy(layer = name) else style
    }

    private fun children(element: XmlElement, placing: Placing, style: SvgStyle) {
        for (child in element.children) read(child, placing, style)
    }

    private fun read(element: XmlElement, around: Placing, outer: SvgStyle) {
        if (element.name in UNDRAWN || sheet.of(element)["display"] == "none") return
        val placing = around.after(svgTransform(element.attributes["transform"].orEmpty()))
        val style = style(element, outer)
        when (element.name) {
            "g", "a", "switch" -> children(element, placing, style)
            "svg" -> children(element, placing.after(Placing.move(element.number("x"), element.number("y"))).after(placing(element)), style)
            "use" -> use(element, placing, style)
            else -> {
                val contours = contours(element)
                if (contours == null) {
                    maker.skip("<${element.name}>")
                } else if (style.isShown) {
                    draw(contours, placing, style)
                }
            }
        }
    }

    private fun use(element: XmlElement, placing: Placing, style: SvgStyle) {
        val used = byId[element.attributes["href"]?.removePrefix("#")]
        if (used == null || depth == MOST_NESTED) return maker.skip("<use>")
        val at = placing.after(Placing.move(element.number("x"), element.number("y")))
        depth++
        if (used.name == "symbol") children(used, at.after(placing(used)), style(used, style)) else read(used, at, style)
        depth--
    }

    private fun draw(contours: List<Contour>, placing: Placing, style: SvgStyle) {
        val placed = contours.map { it.placed(placing) }
        if (maker.isOutline) {
            placed.forEach { maker.lines(it, style.layer) }
        } else {
            if (style.isFilled) maker.area(placed, style.layer, style.isEvenOdd)
            if (style.isStroked) placed.forEach { maker.lines(it, style.layer, style.strokeWidth * placing.scale) }
        }
    }

    /** The outlines of a shape. Null for what is none. */
    private fun contours(element: XmlElement): List<Contour>? = when (element.name) {
        "path" -> svgPath(element.attributes["d"].orEmpty())
        "rect" -> listOfNotNull(rectangle(element))
        "circle" -> round(element, element.number("r"), element.number("r"))
        "ellipse" -> round(element, element.number("rx"), element.number("ry"))
        "line" -> listOf(
            Contour.through(
                listOf(RealPoint(element.number("x1"), element.number("y1")), RealPoint(element.number("x2"), element.number("y2"))),
                isClosed = false,
            ),
        )
        "polyline", "polygon" -> {
            val points = NumberReader(element.attributes["points"].orEmpty()).all().chunked(2).filter { it.size == 2 }
            listOf(Contour.through(points.map { (x, y) -> RealPoint(x, y) }, element.name == "polygon"))
        }
        else -> null
    }

    private fun round(element: XmlElement, x: Double, y: Double): List<Contour> {
        if (x <= 0 || y <= 0) return emptyList()
        return listOf(Contour(listOf(Piece.ellipse(RealPoint(element.number("cx"), element.number("cy")), x, y)), isClosed = true))
    }

    private fun rectangle(element: XmlElement): Contour? {
        val (left, top) = element.number("x") to element.number("y")
        val (width, height) = element.number("width") to element.number("height")
        if (width <= 0 || height <= 0) return null
        val given = element.length("rx") ?: element.length("ry") ?: 0.0
        val x = min(given, width / 2)
        val y = min(element.length("ry") ?: given, height / 2)
        val (right, bottom) = left + width to top + height
        if (x <= 0 || y <= 0) {
            val corners = listOf(RealPoint(left, top), RealPoint(right, top), RealPoint(right, bottom), RealPoint(left, bottom))
            return Contour.through(corners, isClosed = true)
        }
        val centers = listOf(
            RealPoint(right - x, top + y),
            RealPoint(right - x, bottom - y),
            RealPoint(left + x, bottom - y),
            RealPoint(left + x, top + y),
        )
        val corners = centers.mapIndexed { i, center -> Piece.ellipse(center, x, y).copy(from = (i - 1) * PI / 2, sweep = PI / 2) }
        val pieces = corners.flatMapIndexed { i, corner ->
            val next = corners[(i + 1) % corners.size]
            listOf(corner, Piece.Straight(corner.end, next.start)).filter { it !is Piece.Straight || (it.end - it.start).length > SAME }
        }
        return Contour(pieces, isClosed = true)
    }

    private companion object {
        /** The numbers of a view box. */
        const val VIEW = 4
        const val MOST_NESTED = 16
        const val SAME = 1e-9
        val UNDRAWN = setOf(
            "defs", "symbol", "clipPath", "mask", "marker", "pattern", "style", "title", "desc", "metadata", "namedview", "script",
            "linearGradient", "radialGradient", "filter",
        )
    }
}

private val TRANSFORM = Regex("""(\w+)\s*\(([^)]*)\)""")

/** What a `transform` does, each of its parts to what those after it have done. */
internal fun svgTransform(text: String): Placing = TRANSFORM.findAll(text).fold(Placing()) { placing, match ->
    val numbers = NumberReader(match.groupValues[2]).all()
    fun number(i: Int, default: Double = 0.0) = numbers.getOrElse(i) { default }
    fun point(i: Int) = RealPoint(number(i), number(i + 1))
    placing.after(
        when (match.groupValues[1]) {
            "translate" -> Placing(at = point(0))
            "scale" -> Placing.scale(number(0, 1.0), number(1, number(0, 1.0)))
            "rotate" -> Placing(at = point(1)).after(Placing.turn(number(0))).after(Placing(at = -point(1)))
            "skewX" -> Placing(y = RealPoint(tan(number(0) * PI / Placing.HALF_TURN), 1.0))
            "skewY" -> Placing(x = RealPoint(1.0, tan(number(0) * PI / Placing.HALF_TURN)))
            "matrix" -> Placing(point(0), point(2), point(2 + 2))
            else -> Placing()
        },
    )
}
