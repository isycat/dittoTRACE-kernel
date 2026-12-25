package dittotrace.snapping

import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.Circle
import dittotrace.geometry.Curve
import dittotrace.geometry.Line
import dittotrace.geometry.Point
import dittotrace.geometry.Ray
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.geometry.distanceTo
import dittotrace.geometry.limits
import dittotrace.geometry.meetings
import dittotrace.geometry.nearestOnLine
import dittotrace.geometry.rounded
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.toReal
import dittotrace.model.Uuid
import dittotrace.snapping.SnapCandidate.Nature
import dittotrace.snapping.SnapCandidate.Tier
import kotlin.math.sqrt

/** A curve to snap to; as an [isExtension] it only goes on where a shape ends. */
data class SnapPath(val id: SnapId, val curve: Curve, val isExtension: Boolean = false)

/** An item to line up with; only neighbours with the same [parent] make a gap to copy. */
data class SnapBounds(val id: SnapId, val bounds: Box, val parent: Uuid? = null)

/** A point to line up with, as the middle of a pad. */
data class SnapPoint(val id: SnapId, val at: Point, val parent: Uuid? = null)

/** All there is to snap to, kept so that what is near a point is found without a look at the rest. */
class SnapScene(private val paths: List<SnapPath>, bounds: List<SnapBounds> = emptyList(), points: List<SnapPoint> = emptyList()) {
    private val layout by lazy { SnapLayout(bounds, points) }
    private val endless = paths.indices.filter { paths[it].curve.limits() == null }
    private val tree = paths.indices.filter { paths[it].curve.limits() != null }.let { bounded ->
        BoxTree.of(bounded.map { paths[it].curve.limits()!! }, bounded.toIntArray())
    }
    private val byId by lazy { paths.indices.groupBy { paths[it].id } }

    /** The curves within [radius], and where the nearest of them cross. Those named in [extended] go on past their ends. */
    fun curvesNear(source: SnapSource, radius: Int, extended: Set<SnapId> = emptySet()): List<SnapCandidate> {
        val near = ArrayList<NearPath>()
        val limit = radius.toDouble() * radius
        fun offer(path: SnapPath, curve: Curve) {
            if (path.id in source.moving) return
            val distance = curve.nearestOnLine(source.at).squaredDistanceTo(source.at).toDouble()
            if (distance <= limit) near.add(NearPath(path, curve, distance))
        }
        tree.forEach(around(source.at, radius)) { if (paths[it].id !in extended) offer(paths[it], paths[it].curve) }
        for (index in endless) if (paths[index].id !in extended) offer(paths[index], paths[index].curve)
        for (id in extended) for (index in byId[id].orEmpty()) offer(paths[index], paths[index].curve.extended())
        near.sortWith(compareBy({ it.squaredDistance }, { it.path.id }))

        val curves = near.take(MOST_CURVES).map { it.candidate(radius, it.path.id in extended) }
        val crossed = near.take(MOST_CROSSED)
        return curves +
            crossed.indices.flatMap { i -> (i + 1 until crossed.size).flatMap { crossed[i].crossings(crossed[it], source.at, radius) } }
    }

    /** Where a line from the other end of the moved segment touches a circle or an arc, or meets it at a right angle. */
    fun contactsNear(source: SnapSource, radius: Int, tangents: Boolean, normals: Boolean): List<SnapCandidate> {
        val leg = source.leg ?: return emptyList()
        val kinds = listOfNotNull(SnapId.Kind.TANGENT.takeIf { tangents }, SnapId.Kind.NORMAL.takeIf { normals })
        val found = ArrayList<SnapCandidate>()
        tree.forEach(around(source.at, radius + CONTACT_TOLERANCE)) { index ->
            val path = paths[index]
            val curve = path.curve
            if (path.id in source.moving || (curve !is Circle && curve !is Arc)) return@forEach
            for (kind in kinds) {
                contacts(curve, leg, kind).forEachIndexed { branch, at ->
                    val isOnCurve = curve !is Arc || curve.nearestPoint(at).distanceTo(at) <= CONTACT_TOLERANCE
                    if (at.distanceTo(source.at) > radius || !isOnCurve) return@forEachIndexed
                    val id = path.id.derived(kind, path.id.feature, branch)
                    found += pointCandidate(id, Nature.CONTACT, at, source.at, radius).copy(guides = listOf(SnapGuide(leg, at)))
                }
            }
        }
        return found
    }

    /** Where the sides and the middle of the moved box line up with those of others. */
    fun alignmentsNear(source: SnapSource, radius: Int): List<SnapCandidate> = layout.alignments(source, radius)

    /** Where the moved box leaves equal gaps on both sides, or a gap as wide as one beside it. */
    fun gapsNear(source: SnapSource, radius: Int): List<SnapCandidate> = layout.gaps(source, radius)

    private class NearPath(val path: SnapPath, val curve: Curve, val squaredDistance: Double) {
        fun candidate(radius: Int, isExtended: Boolean): SnapCandidate {
            val isOpen = path.isExtension || curve is Line || curve is Ray
            val nature = if (isExtended || isOpen) Nature.EXTENSION else Nature.CURVE
            return SnapCandidate(path.id, Tier.OBJECT, nature, SnapPlace.On(curve), sqrt(squaredDistance) / maxOf(1, radius))
        }

        fun crossings(other: NearPath, near: Point, radius: Int): List<SnapCandidate> {
            val one = curve.direction
            val two = other.curve.direction
            if (one != null && two != null && one.cross(two) == 0L) return emptyList()
            return curve.meetings(other.curve).distinct().sorted().mapIndexedNotNull { branch, at ->
                if (at.distanceTo(near) > radius) return@mapIndexedNotNull null
                pointCandidate(SnapId.crossing(path.id, other.path.id, branch), Nature.CROSSING, at, near, radius)
            }
        }
    }

    companion object {
        /** How many curves are offered, and how many of the nearest are crossed with each other. */
        private const val MOST_CURVES = 64
        private const val MOST_CROSSED = 12
        private const val CONTACT_TOLERANCE = 2

        private fun around(p: Point, radius: Int) = Box(p.x, p.y, p.x, p.y).inflated(radius)

        private fun pointCandidate(id: SnapId, nature: Nature, at: Point, near: Point, radius: Int) =
            SnapCandidate(id, Tier.OBJECT, nature, SnapPlace.At(at), at.distanceTo(near) / maxOf(1, radius))

        private val Curve.direction: Point?
            get() = when (this) {
                is Segment -> b - a
                is Line -> through.b - through.a
                is Ray -> through - start
                else -> null
            }

        private fun Curve.extended(): Curve = when (this) {
            is Segment -> Line(this)
            is Ray -> Line(segment)
            else -> this
        }
    }
}

/** Where a line from [leg] touches the full circle of [curve], or meets it at a right angle. */
private fun contacts(curve: Curve, leg: Point, kind: SnapId.Kind): List<Point> {
    val center = if (curve is Circle) curve.center else (curve as Arc).center
    val size = if (curve is Circle) curve.radius.toDouble() else (curve as Arc).radius
    val delta = (leg - center).toReal()
    val squared = delta.squaredLength
    val offsets = when {
        squared == 0.0 -> emptyList()
        kind == SnapId.Kind.NORMAL -> (delta * (size / sqrt(squared))).let { listOf(it, -it) }
        squared < size * size -> emptyList()
        else -> {
            val along = delta * (size * size / squared)
            val across = delta.perpendicular * (size * sqrt(squared - size * size) / squared)
            listOf(along + across, along - across)
        }
    }
    return offsets.map { (center.toReal() + it).rounded() }
}
