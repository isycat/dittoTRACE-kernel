package dittotrace.schematic.snapping

import dittotrace.drawing.Figure
import dittotrace.drawing.curve
import dittotrace.geometry.Box
import dittotrace.geometry.Curve
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.distanceTo
import dittotrace.geometry.nearestOnLine
import dittotrace.schematic.Drawing
import dittotrace.schematic.Line
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Symbol
import dittotrace.schematic.body
import dittotrace.schematic.connectionPoints
import dittotrace.schematic.view.SheetView
import dittotrace.snapping.DragOrigin
import dittotrace.snapping.ItemAnchor
import dittotrace.snapping.OwnShape
import dittotrace.snapping.SnapAngles
import dittotrace.snapping.SnapBounds
import dittotrace.snapping.SnapCandidate
import dittotrace.snapping.SnapCandidate.Nature
import dittotrace.snapping.SnapCandidate.Tier
import dittotrace.snapping.SnapGrid
import dittotrace.snapping.SnapId
import dittotrace.snapping.SnapLines
import dittotrace.snapping.SnapPath
import dittotrace.snapping.SnapPlace
import dittotrace.snapping.SnapPoint
import dittotrace.snapping.SnapRange
import dittotrace.snapping.SnapResolver
import dittotrace.snapping.SnapResult
import dittotrace.snapping.SnapScene
import dittotrace.snapping.SnapSource
import dittotrace.snapping.SnapTrial
import dittotrace.snapping.candidates
import dittotrace.snapping.center
import dittotrace.snapping.extensions
import dittotrace.snapping.heldAt
import dittotrace.snapping.nearestTo

/** What of a sheet is snapped to. */
data class SheetTargets(
    /** Points of what can be wired. */
    val connections: Boolean = true,
    /** Points of all else that is drawn. */
    val graphics: Boolean = true,
    /** Anywhere on a line, and where lines cross, not just the points of items. */
    val curves: Boolean = true,
    /** Where a line from the other end of the edited segment touches a circle or meets it at a right angle. */
    val contacts: Boolean = false,
    /** Lines through the sides and middles of items and through pins, and equal gaps between items. */
    val layout: Boolean = false,
    /** Where items count for [layout], as what is seen; null for the whole sheet. */
    val area: Box? = null,
)

/** Where the point is, and what goes for it there. */
data class SheetQuery(
    val at: Point,
    val range: SnapRange,
    val grid: SnapGrid? = null,
    val angles: SnapAngles? = null,
    val lines: SnapLines? = null,
    /** The rest of the item of which only one point is moved. */
    val own: OwnShape? = null,
    /** Where the point was that is moved, before it moved, and what the moved items are held by there. */
    val grip: DragOrigin? = null,
    /** The handles of items whose lines go on past their ends, as the last few that were snapped to. */
    val extended: List<Int> = emptyList(),
    /** Points that are not snapped to. */
    val except: Set<Point> = emptySet(),
)

/** What a point has snapped to: maybe the [anchor] of [items], the nearest to the cursor first. */
class SheetSnap internal constructor(
    val result: SnapResult,
    val anchor: ItemAnchor?,
    val items: List<Int>,
    internal val angles: SnapAngles?,
) {
    val at: Point get() = result.at
}

/** Finds what a point on a sheet snaps to while the items [moving] are moved with it. One is made for each drag. */
class SheetSnapping(
    private val view: SheetView,
    moving: Collection<Int> = emptyList(),
    private val targets: SheetTargets = SheetTargets(),
) {
    private val file = view.file
    private val moving = file.withMembers(moving)
    private val movedBox = this.moving.map(::layoutBox).filterNot { it.isEmpty }.reduceOrNull(Box::merged)
    private val layout by lazy { layoutScene() }

    /** What [query] snaps to, where [trial] says what is possible. What was snapped to [before] is held on to for a little longer. */
    fun snap(query: SheetQuery, before: SheetSnap? = null, trial: SnapTrial = SnapResolver.FREELY): SheetSnap {
        val at = query.at
        val range = query.range
        val held = before?.result?.accepted.orEmpty().filterTo(HashSet()) {
            it.kind != SnapId.Kind.ANGLE_BRANCH || query.angles == before?.angles
        }
        val near = view.near(Box(at.x, at.y, at.x, at.y).inflated(range.release)).filter(::isTarget)
        val source = SnapSource(at, query.own?.leg, bounds = movedBox, grip = query.grip?.at, held = query.grip?.held)
        val anchors = anchors(near, query, held)
        val candidates = buildList {
            query.angles?.let { addAll(it.candidates(at, range, query.grid)) }
            anchors.mapTo(this) { it.candidate }
            query.own?.let { addAll(it.candidates(at, range)) }
            query.lines?.let { addAll(it.candidates(at, range, held)) }
            if (targets.curves || targets.contacts) {
                val scene = SnapScene(paths(near, query).filter { it.curve.nearestOnLine(at) !in query.except })
                if (targets.curves) addAll(scene.curvesNear(source, range.near))
                addAll(scene.contactsNear(source, range.near, tangents = targets.contacts, normals = targets.contacts))
            }
            if (targets.layout && movedBox != null) {
                addAll(layout.alignmentsNear(source, range.near))
                addAll(layout.gapsNear(source, range.near))
            }
            query.grid?.let { addAll(it.candidates(at, range)) }
        }.filter { (it.place as? SnapPlace.At)?.point !in query.except }
        val retained = before?.anchor?.let { anchorId(before.items, it) } ?: held.find { it.kind == SnapId.Kind.ANGLE_BRANCH }
        val result = SnapResolver(retained, held, trial = trial).resolve(at, candidates)
        val reached = anchors.find { it.candidate.id in result.accepted }
        return SheetSnap(result, reached?.anchor, reached?.items.orEmpty(), query.angles)
    }

    /**
     * Where the moved items are best held when they are dragged from [at]: the nearest of their places and corners, or if those
     * are farther than [cornerReach], the nearest point on their outline. Where some can be wired, only these count.
     */
    fun dragOrigin(at: Point, cornerReach: Int): DragOrigin {
        val moved = moving.map { file.items[it] }
        val counted = moved.filter { it.isConnectable }.ifEmpty { moved }
        val anchor = counted.flatMap { file.anchors(it, at) }.nearestTo(at, cornerReach) { it } ?: return DragOrigin(at)
        val isPin = moved.any { it is Symbol && anchor.at in file.connectionPoints(it) }
        return DragOrigin(anchor.at, if (isPin) SnapSource.Held.Anchor else movedBox?.heldAt(anchor.at))
    }

    private fun isTarget(handle: Int) =
        handle !in moving && (if (file.items[handle].isConnectable) targets.connections else targets.graphics)

    private class Reached(val anchor: ItemAnchor, val items: List<Int>, val candidate: SnapCandidate)

    /** The points of the items [near] the cursor that it catches, those at one place taken together. */
    private fun anchors(near: List<Int>, query: SheetQuery, held: Set<SnapId>): List<Reached> {
        val places = LinkedHashMap<Point, MutableList<Pair<ItemAnchor, Int>>>()
        for (handle in near) {
            for (anchor in file.anchors(file.items[handle], query.at)) {
                if (anchor.isTarget && anchor.at.distanceTo(query.at) <= query.range.release) {
                    places.getOrPut(anchor.at, ::ArrayList) += anchor to handle
                }
            }
        }
        return places.values.mapNotNull { found ->
            val items = found.map { it.second }.distinct()
            val anchor = found.first().first
            val id = anchorId(items, anchor)
            val distance = anchor.at.distanceTo(query.at)
            if (distance > (if (id in held) query.range.release else query.range.catch)) return@mapNotNull null
            Reached(anchor, items, SnapCandidate(id, Tier.OBJECT, Nature.ANCHOR, SnapPlace.At(anchor.at), distance / query.range.scale))
        } + extendedCenters(query)
    }

    private fun anchorId(items: List<Int>, anchor: ItemAnchor): SnapId =
        SnapId.together(SnapId.Kind.ANCHOR, items.map { file.items[it].id } + SnapId.of(SnapId.Kind.ANCHOR, anchor.at).target)

    private fun paths(near: List<Int>, query: SheetQuery): List<SnapPath> = near.mapNotNull { handle ->
        val item = file.items[handle]
        item.curve?.let { SnapPath(SnapId(SnapId.Kind.ITEM, item.id), it) }
    } + extended(query).flatMap { it.figure?.extensions(it.id).orEmpty() } + query.own?.paths.orEmpty()

    private fun extended(query: SheetQuery) = query.extended.mapNotNull { handle -> file.items.find(handle)?.takeIf { isTarget(handle) } }

    /** The centres of extended items, which are snapped to from anywhere, but after points of what is near. */
    private fun extendedCenters(query: SheetQuery): List<Reached> = query.extended.mapNotNull { handle ->
        val item = file.items.find(handle)?.takeIf { isTarget(handle) } ?: return@mapNotNull null
        val center = item.figure?.center ?: return@mapNotNull null
        val distance = center.distanceTo(query.at).takeIf { it <= query.range.catch } ?: return@mapNotNull null
        val id = SnapId(SnapId.Kind.CONSTRUCTED_ANCHOR, item.id)
        val candidate = SnapCandidate(id, Tier.OBJECT, Nature.CONSTRUCTED_POINT, SnapPlace.At(center), distance / query.range.scale)
        Reached(ItemAnchor(center, ItemAnchor.Role.ORIGIN), listOf(handle), candidate)
    }

    /** What an item takes up when items are arranged: symbols without their fields. */
    private fun layoutBox(handle: Int): Box {
        val item = file.items[handle]
        return if (item is Symbol) view.texts.symbols.body(PlacedSymbol(view.place, item)) else view.box(handle)
    }

    private fun layoutScene(): SnapScene {
        val others = view.near(targets.area ?: view.extent).filter(::isTarget)
        return SnapScene(
            emptyList(),
            others.map { SnapBounds(SnapId(SnapId.Kind.ITEM, file.items[it].id), layoutBox(it), null) },
            others.map { file.items[it] }.filterIsInstance<Symbol>().flatMap { symbol ->
                file.connectionPoints(symbol).mapIndexed { i, at ->
                    SnapPoint(SnapId(SnapId.Kind.ANCHOR, symbol.id, branch = i), at, symbol.id)
                }
            },
        )
    }

    private companion object {
        val SchematicItem.figure: Figure? get() = when (this) {
            is Line -> Figure.Segment(start, end)
            is Drawing -> graphic.figure
            else -> null
        }

        val SchematicItem.curve: Curve? get() = if (this is Line) Segment(start, end) else figure?.curve()
    }
}
