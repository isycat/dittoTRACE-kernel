package dittotrace.drawing.files

import dittotrace.geometry.RealPoint
import dittotrace.syntax.parseDouble
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan

/**
 * Reads the lines, arcs, circles, polylines, ellipses and splines of a DXF file, also those in blocks that it places. The file has to
 * be a text one. One that makes no sense throws an [IllegalArgumentException].
 */
fun readDxf(text: String, use: DrawingUse = DrawingUse()): ReadDrawing {
    require(!text.startsWith("AutoCAD Binary DXF")) { "It is a binary DXF file. Save it as a text (ASCII) one." }
    val sections = dxfSections(dxfGroups(text))
    val entities = requireNotNull(sections["ENTITIES"]) { "It has no ENTITIES section, so nothing is drawn in it." }
    val code = sections["HEADER"]?.let(::dxfUnits) ?: 0
    val millimetres = UNITS[code]
    val notices = when {
        code == 0 -> listOf("The file does not say its units, so millimetres were taken.")
        millimetres == null -> listOf("The units of the file (code $code) are not known, so millimetres were taken.")
        else -> emptyList()
    }
    val maker = ShapeMaker(use)
    val unit = use.unit * (millimetres ?: 1.0)
    DxfReader(maker, dxfBlocks(sections["BLOCKS"].orEmpty())).read(dxfRecords(entities), Placing.scale(unit, -unit), "")
    return maker.drawing(notices)
}

/** Millimetres in each unit that a file can name: inches, feet, miles, millimetres and on. */
private val UNITS = mapOf(
    1 to 25.4,
    2 to 304.8,
    3 to 1_609_344.0,
    4 to 1.0,
    5 to 10.0,
    6 to 1000.0,
    7 to 1_000_000.0,
    8 to 25.4e-6,
    9 to 0.0254,
    10 to 914.4,
    11 to 1e-7,
    12 to 1e-6,
    13 to 1e-3,
    14 to 100.0,
)

internal class DxfGroup(val code: Int, val value: String) {
    fun isMarker(name: String) = code == 0 && value == name
}

private fun dxfGroups(text: String): List<DxfGroup> {
    val lines = text.lines().dropLastWhile { it.isBlank() }
    return (0 until lines.size - 1 step 2).map { at ->
        val code = requireNotNull(lines[at].trim().toIntOrNull()) { "It is not a DXF file: line ${at + 1} is not a group code." }
        DxfGroup(code, lines[at + 1].trim())
    }
}

private fun dxfSections(groups: List<DxfGroup>): Map<String, List<DxfGroup>> {
    val sections = LinkedHashMap<String, List<DxfGroup>>()
    var at = 0
    while (at < groups.size - 1) {
        if (groups[at].isMarker("SECTION") && groups[at + 1].code == 2) {
            val end = (at + 2 until groups.size).firstOrNull { groups[it].isMarker("ENDSEC") } ?: groups.size
            sections[groups[at + 1].value] = groups.subList(at + 2, end)
            at = end
        }
        at++
    }
    return sections
}

private fun dxfUnits(header: List<DxfGroup>): Int? {
    val at = header.indexOfFirst { it.code == VARIABLE && it.value == "\$INSUNITS" }
    return if (at < 0) null else header.getOrNull(at + 1)?.value?.toIntOrNull()
}

private const val VARIABLE = 9

/** The entities, each with its kind and what is said of it. */
private fun dxfRecords(groups: List<DxfGroup>): List<DxfEntity> {
    val starts = groups.indices.filter { groups[it].code == 0 }
    return starts.mapIndexed { i, start ->
        DxfEntity(groups[start].value, groups.subList(start + 1, starts.getOrNull(i + 1) ?: groups.size))
    }
}

private class DxfBlock(val base: RealPoint, val entities: List<DxfEntity>)

private fun dxfBlocks(groups: List<DxfGroup>): Map<String, DxfBlock> {
    val blocks = HashMap<String, DxfBlock>()
    var open: DxfEntity? = null
    val entities = ArrayList<DxfEntity>()
    for (record in dxfRecords(groups)) {
        when (record.kind) {
            "BLOCK" -> {
                open = record
                entities.clear()
            }
            "ENDBLK" -> open?.let { blocks[it.text(DxfEntity.NAME)] = DxfBlock(it.point(), entities.toList()) }
            else -> entities += record
        }
    }
    return blocks
}

/** What a DXF file says of one thing, by group codes. */
internal class DxfEntity(val kind: String, private val groups: List<DxfGroup>) {
    fun text(code: Int): String = groups.find { it.code == code }?.value.orEmpty()

    fun number(code: Int, default: Double = 0.0): Double = groups.find { it.code == code }?.let { parseDouble(it.value) } ?: default

    fun numbers(code: Int): List<Double> = groups.filter { it.code == code }.map { parseDouble(it.value) ?: 0.0 }

    fun int(code: Int): Int = text(code).toIntOrNull() ?: 0

    /** The point whose x has [code] and whose y the code ten above that. */
    fun point(code: Int = X): RealPoint = RealPoint(number(code), number(code + NEXT_WAY))

    fun points(code: Int = X): List<RealPoint> = numbers(code).zip(numbers(code + NEXT_WAY), ::RealPoint)

    val layer: String get() = text(LAYER)

    /** What puts the plane of the entity into that of the drawing. Null where the two are not parallel. */
    val plane: Placing? get() = when {
        number(EXTRUSION) != 0.0 || number(EXTRUSION + NEXT_WAY) != 0.0 -> null
        number(EXTRUSION + 2 * NEXT_WAY, 1.0) < 0 -> Placing.scale(-1.0, 1.0)
        else -> Placing()
    }

    /** The corners of a light polyline, each with the bulge of what follows it. */
    fun corners(): List<Pair<RealPoint, Double>> {
        val corners = ArrayList<Pair<RealPoint, Double>>()
        for (group in groups) {
            val value = if (group.code == X || group.code == X + NEXT_WAY ||
                group.code == BULGE
            ) {
                parseDouble(group.value) ?: 0.0
            } else {
                continue
            }
            when (group.code) {
                X -> corners += RealPoint(value, 0.0) to 0.0
                BULGE -> corners.removeLastOrNull()?.let { corners += it.first to value }
                X + NEXT_WAY -> corners.removeLastOrNull()?.let { corners += RealPoint(it.first.x, value) to it.second }
            }
        }
        return corners
    }

    companion object {
        const val NAME = 2
        const val LAYER = 8
        const val X = 10
        const val NEXT_WAY = 10
        const val BULGE = 42
        const val EXTRUSION = 210
    }
}

private class DxfReader(private val maker: ShapeMaker, private val blocks: Map<String, DxfBlock>) {
    private var polyline: DxfEntity? = null
    private val corners = ArrayList<Pair<RealPoint, Double>>()
    private var depth = 0

    /** Draws [entities]. Those on the layer 0 of a block are on the layer [around] of what places it. */
    fun read(entities: List<DxfEntity>, placing: Placing, around: String) {
        for (entity in entities) {
            val layer = entity.layer.takeIf { it != "0" || around.isEmpty() } ?: around
            when (entity.kind) {
                "VERTEX" -> corners += entity.point() to entity.number(DxfEntity.BULGE)
                "POLYLINE" -> {
                    polyline = entity
                    corners.clear()
                }
                else -> read(entity, placing, layer)
            }
        }
    }

    private fun read(entity: DxfEntity, placing: Placing, layer: String) {
        val plane = (if (entity.kind == "SEQEND") polyline ?: return else entity).plane
        val contour = when {
            entity.int(ON_SHEET) == 1 -> return
            entity.kind == "INSERT" -> return insert(entity, placing, layer)
            plane == null -> null
            else -> contour(entity)
        }
        if (contour == null || plane == null) {
            maker.skip(entity.kind)
        } else {
            maker.lines(contour.placed(placing.after(plane)), layer)
        }
    }

    private fun contour(entity: DxfEntity): Contour? = when (entity.kind) {
        "LINE" -> Contour.through(listOf(entity.point(), entity.point(SECOND_X)), isClosed = false)
        "CIRCLE" -> Contour(listOf(Piece.circle(entity.point(), entity.number(RADIUS))), isClosed = true)
        "ARC" -> arc(entity)
        "ELLIPSE" -> ellipse(entity)
        "LWPOLYLINE" -> contour(entity.corners(), entity.int(FLAGS) and 1 != 0)
        "SPLINE" -> dxfSpline(entity)
        "SEQEND" -> polyline?.takeIf { it.int(FLAGS) and NOT_FLAT == 0 }?.let { contour(corners.toList(), it.int(FLAGS) and 1 != 0) }
        else -> null
    }

    private fun arc(entity: DxfEntity): Contour {
        val from = entity.number(START_ANGLE) * PI / Placing.HALF_TURN
        val circle = Piece.circle(entity.point(), entity.number(RADIUS))
        return Contour(
            listOf(circle.copy(from = from, sweep = sweep(from, entity.number(END_ANGLE) * PI / Placing.HALF_TURN))),
            isClosed = false,
        )
    }

    private fun ellipse(entity: DxfEntity): Contour {
        val major = entity.point(SECOND_X)
        val from = entity.number(START)
        val sweep = sweep(from, entity.number(END, 2 * PI))
        val round = Piece.Round(entity.point(), major, major.perpendicular * entity.number(RADIUS), from, sweep)
        return Contour(listOf(round), round.isWhole)
    }

    private fun sweep(from: Double, to: Double): Double = (to - from).mod(2 * PI).let { if (it <= SAME) 2 * PI else it }

    /** Lines between [corners], bent where these have a bulge: the tangent of a quarter of the angle of the arc. */
    private fun contour(corners: List<Pair<RealPoint, Double>>, isClosed: Boolean): Contour {
        val next = if (isClosed) corners.drop(1) + corners.take(1) else corners.drop(1)
        val pieces = corners.zip(next).mapNotNull { (from, to) ->
            val (a, b) = from.first to to.first
            if (a == b) {
                null
            } else if (from.second == 0.0) {
                Piece.Straight(a, b)
            } else {
                bent(a, b, from.second)
            }
        }
        return Contour(pieces, isClosed)
    }

    private fun bent(from: RealPoint, to: RealPoint, bulge: Double): Piece {
        val chord = to - from
        val center = (from + to) * HALF + chord.perpendicular * ((1 - bulge * bulge) / (QUARTERS * bulge))
        val x = from - center
        return Piece.Round(center, x, x.perpendicular, 0.0, QUARTERS * atan(bulge))
    }

    private fun insert(entity: DxfEntity, placing: Placing, layer: String) {
        val block = blocks[entity.text(DxfEntity.NAME)]
        val plane = entity.plane
        if (block == null || plane == null || depth == MOST_NESTED) return maker.skip(entity.kind)
        val turned = Placing.turn(entity.number(START_ANGLE)).after(Placing.scale(entity.number(SCALE_X, 1.0), entity.number(SCALE_Y, 1.0)))
        val own = turned.after(Placing(at = -block.base))
        depth++
        for (row in 0 until maxOf(1, entity.int(ROWS))) {
            for (column in 0 until maxOf(1, entity.int(FLAGS))) {
                val step = Placing.turn(entity.number(START_ANGLE))
                    .of(RealPoint(column * entity.number(COLUMN_STEP), row * entity.number(ROW_STEP)))
                val at = placing.after(plane).after(Placing(at = entity.point() + step)).after(own)
                if (abs(at.growth) > 0) read(block.entities, at, layer)
            }
        }
        depth--
    }

    private companion object {
        const val SECOND_X = 11
        const val RADIUS = 40
        const val START = 41
        const val END = 42
        const val START_ANGLE = 50
        const val END_ANGLE = 51
        const val ON_SHEET = 67
        const val FLAGS = 70
        const val ROWS = 71
        const val SCALE_X = 41
        const val SCALE_Y = 42
        const val COLUMN_STEP = 44
        const val ROW_STEP = 45

        /** The flags of polylines in space and of meshes. */
        const val NOT_FLAT = 8 or 16 or 64
        const val HALF = 0.5
        const val QUARTERS = 4
        const val SAME = 1e-12
        const val MOST_NESTED = 16
    }
}
