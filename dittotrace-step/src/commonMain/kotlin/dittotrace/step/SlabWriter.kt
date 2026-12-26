package dittotrace.step

import dittotrace.geometry.RealPoint
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/** Writes slabs as solids with exact faces: flat ones, cylinders and cones. */
internal class SlabWriter(private val writer: StepWriter) {
    /** An edge and which way it is gone along. */
    private class Way(val edge: Int, val isForward: Boolean) {
        val back: Way get() = Way(edge, !isForward)
    }

    /** The number of the solid, or of the surface where the slab is only that. */
    fun write(slab: Slab, name: String): Int {
        if (slab.isSheet) return sheet(slab, name)
        val faces = ArrayList<Int>()
        val tops = ArrayList<List<Way>>()
        val bottoms = ArrayList<List<Way>>()
        fun add(walls: Walls) {
            faces += walls.faces
            tops += walls.top
            bottoms += walls.bottom.asReversed().map { it.back }
        }
        when (val rim = slab.rim) {
            is Rim.Line -> add(walls(rim.contour, slab))
            is Rim.Circle -> add(roundWalls(rim, slab))
        }
        for (hole in slab.holes) add(walls(hole, slab))
        for (bore in slab.bores) {
            val rings = bore.rings.map { circle(bore.center, it.radius, it.z) }
            for (i in 1..rings.lastIndex) faces += wall(bore, i, rings)
            if (slab.top - bore.rings.first().z < TOUCH) {
                tops += listOf(rings.first().back)
            } else {
                faces += flat(bore.center.at(bore.rings.first().z), DOWN, listOf(listOf(rings.first().back)))
            }
            if (bore.rings.last().z - slab.bottom < TOUCH) {
                bottoms += listOf(rings.last())
            } else {
                faces += flat(bore.center.at(bore.rings.last().z), UP, listOf(listOf(rings.last())))
            }
        }
        val corner = cornerOf(slab)
        faces += flat(corner.at(slab.top), UP, tops)
        faces += flat(corner.at(slab.bottom), DOWN, bottoms)
        return writer.add("MANIFOLD_SOLID_BREP(${quoted(name)},#${writer.add("CLOSED_SHELL('',${list(faces)})")})")
    }

    private fun cornerOf(slab: Slab) = when (val rim = slab.rim) {
        is Rim.Line -> rim.contour.corners.first().at
        is Rim.Circle -> rim.center
    }

    private fun sheet(slab: Slab, name: String): Int {
        fun loop(contour: Contour): List<Way> {
            val corners = contour.corners.map { vertex(it.at.at(slab.top)) }
            return contour.corners.indices.map { side(contour, it, slab.top, corners) }
        }
        val rim = when (val rim = slab.rim) {
            is Rim.Line -> loop(rim.contour)
            is Rim.Circle -> listOf(circle(rim.center, rim.radius, slab.top))
        }
        val bores = slab.bores.map { listOf(circle(it.center, it.widest, slab.top).back) }
        val loops = listOf(rim) + slab.holes.map(::loop) + bores
        val seen = if (slab.isFront) loops else loops.map { loop -> loop.asReversed().map { it.back } }
        val face = flat(cornerOf(slab).at(slab.top), if (slab.isFront) UP else DOWN, seen)
        return writer.add("SHELL_BASED_SURFACE_MODEL(${quoted(name)},(#${writer.add("OPEN_SHELL('',(#$face))")}))")
    }

    /** What goes up from a contour, and its edges at both ends as the contour goes. */
    private class Walls(val faces: List<Int>, val top: List<Way>, val bottom: List<Way>)

    private fun walls(contour: Contour, slab: Slab): Walls {
        val corners = contour.corners
        val low = corners.map { vertex(it.at.at(slab.bottom)) }
        val high = corners.map { vertex(it.at.at(slab.top)) }
        val posts = corners.mapIndexed { i, corner -> post(corner.at.at(slab.bottom), low[i], high[i]) }
        val bottom = corners.indices.map { side(contour, it, slab.bottom, low) }
        val top = corners.indices.map { side(contour, it, slab.top, high) }
        val faces = corners.indices.map { i ->
            val next = (i + 1) % corners.size
            val loop = listOf(bottom[i], posts[next], top[i].back, posts[i].back)
            val from = corners[i]
            val about = from.about
            if (about == null) {
                val way = corners[next].at - from.at
                flat(from.at.at(slab.bottom), Place(way.y / way.length, -way.x / way.length, 0.0), listOf(loop), UP)
            } else {
                round(about.at(slab.bottom), (from.at - about).length, loop, from.turnsLeft)
            }
        }
        return Walls(faces, top, bottom)
    }

    private fun roundWalls(rim: Rim.Circle, slab: Slab): Walls {
        val low = circle(rim.center, rim.radius, slab.bottom)
        val high = circle(rim.center, rim.radius, slab.top)
        val seam = seam(rim.center, Ring(slab.top, rim.radius) to high, Ring(slab.bottom, rim.radius) to low)
        val face = round(rim.center.at(slab.bottom), rim.radius, listOf(low, seam, high.back, seam.back), isOutside = true)
        return Walls(listOf(face), listOf(high), listOf(low))
    }

    /** The wall of a hole between the ring before [index] and that one. */
    private fun wall(bore: Bore, index: Int, circles: List<Way>): Int {
        val upper = bore.rings[index - 1]
        val lower = bore.rings[index]
        val high = circles[index - 1]
        val low = circles[index]
        if (upper.z - lower.z < TOUCH) {
            val at = bore.center.at(upper.z)
            return if (upper.radius > lower.radius) {
                flat(at, UP, listOf(listOf(high), listOf(low.back)))
            } else {
                flat(at, DOWN, listOf(listOf(low.back), listOf(high)))
            }
        }
        val seam = seam(bore.center, upper to high, lower to low)
        val loop = listOf(low.back, seam, high, seam.back)
        if (abs(upper.radius - lower.radius) < TOUCH) return round(bore.center.at(lower.z), lower.radius, loop, isOutside = false)
        val widensUp = upper.radius > lower.radius
        val start = if (widensUp) lower else upper
        val axis = writer.placement(bore.center.at(start.z), if (widensUp) UP else DOWN, RIGHT)
        val angle = atan2(abs(upper.radius - lower.radius), upper.z - lower.z)
        val cone = writer.add("CONICAL_SURFACE('',#$axis,${number(start.radius)},${number(angle)})")
        return face(cone, listOf(loop), isAlong = false)
    }

    /** The straight line on the wall of a round body where its face starts and ends. */
    private fun seam(center: RealPoint, upper: Pair<Ring, Way>, lower: Pair<Ring, Way>): Way {
        val from = Place(center.x + lower.first.radius, center.y, lower.first.z)
        val to = Place(center.x + upper.first.radius, center.y, upper.first.z)
        return Way(line(from, to, starts.getValue(lower.second.edge), starts.getValue(upper.second.edge)), true)
    }

    /** The corner that each circle starts at. */
    private val starts = HashMap<Int, Int>()

    private fun circle(center: RealPoint, radius: Double, z: Double): Way {
        val start = vertex(Place(center.x + radius, center.y, z))
        val curve = writer.add("CIRCLE('',#${writer.placement(center.at(z), UP, RIGHT)},${number(radius)})")
        val edge = writer.add("EDGE_CURVE('',#$start,#$start,#$curve,.T.)")
        starts[edge] = start
        return Way(edge, true)
    }

    private fun vertex(at: Place) = writer.add("VERTEX_POINT('',#${writer.point(at)})")

    private fun post(at: Place, from: Int, to: Int): Way {
        val line = writer.add("LINE('',#${writer.point(at)},#${writer.add("VECTOR('',#${writer.direction(UP)},1.)")})")
        return Way(writer.add("EDGE_CURVE('',#$from,#$to,#$line,.T.)"), true)
    }

    private fun line(from: Place, to: Place, start: Int, end: Int): Int {
        val way = Place(to.x - from.x, to.y - from.y, to.z - from.z)
        val length = sqrt(way.x * way.x + way.y * way.y + way.z * way.z)
        val direction = writer.direction(Place(way.x / length, way.y / length, way.z / length))
        val line = writer.add("LINE('',#${writer.point(from)},#${writer.add("VECTOR('',#$direction,1.)")})")
        return writer.add("EDGE_CURVE('',#$start,#$end,#$line,.T.)")
    }

    /** The edge from corner [index] of [contour] to the next at the height [z], between two of [vertices]. */
    private fun side(contour: Contour, index: Int, z: Double, vertices: List<Int>): Way {
        val corner = contour.corners[index]
        val next = (index + 1) % contour.corners.size
        val from = vertices[index]
        val to = vertices[next]
        val about = corner.about ?: return Way(line(corner.at.at(z), contour.corners[next].at.at(z), from, to), true)
        val spoke = corner.at - about
        val axis = writer.placement(
            about.at(z),
            if (corner.turnsLeft) UP else DOWN,
            Place(spoke.x / spoke.length, spoke.y / spoke.length, 0.0),
        )
        val curve = writer.add("CIRCLE('',#$axis,${number(spoke.length)})")
        return Way(writer.add("EDGE_CURVE('',#$from,#$to,#$curve,.T.)"), true)
    }

    private fun flat(at: Place, normal: Place, loops: List<List<Way>>, reference: Place = RIGHT): Int =
        face(writer.add("PLANE('',#${writer.placement(at, normal, reference)})"), loops, isAlong = true)

    /** A face on a cylinder that is seen from outside of it, or from its middle. */
    private fun round(at: Place, radius: Double, loop: List<Way>, isOutside: Boolean): Int {
        val surface = writer.add("CYLINDRICAL_SURFACE('',#${writer.placement(at, UP, RIGHT)},${number(radius)})")
        return face(surface, listOf(loop), isOutside)
    }

    /** A face with its rim first in [loops], which go against the clock for who looks at it. */
    private fun face(surface: Int, loops: List<List<Way>>, isAlong: Boolean): Int {
        val bounds = loops.mapIndexed { i, loop ->
            val edges = loop.map { writer.add("ORIENTED_EDGE('',*,*,#${it.edge},${flag(it.isForward)})") }
            val kind = if (i == 0) "FACE_OUTER_BOUND" else "FACE_BOUND"
            writer.add("$kind('',#${writer.add("EDGE_LOOP('',${list(edges)})")},.T.)")
        }
        return writer.add("ADVANCED_FACE('',${list(bounds)},#$surface,${flag(isAlong)})")
    }

    private fun flag(value: Boolean) = if (value) ".T." else ".F."

    private companion object {
        /** Heights closer than this are the same. */
        const val TOUCH = 1e-6
    }
}
