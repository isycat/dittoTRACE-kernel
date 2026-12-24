package dittotrace.board.snapping

import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.DrillMap
import dittotrace.board.ItemKey
import dittotrace.board.LocalGrid
import dittotrace.board.TrackArc
import dittotrace.board.view.BoardView
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PictureForm
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.withMembers
import dittotrace.drawing.Figure
import dittotrace.drawing.curve
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.Curve
import dittotrace.geometry.Point
import dittotrace.geometry.Ray
import dittotrace.geometry.Segment
import dittotrace.geometry.nearestOnLine
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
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
import dittotrace.snapping.heldAt

/** What of a board is snapped to. */
data class SnapTargets(
    /** Only what is on any of these layers. */
    val layers: LayerSet = LayerSet.ALL,
    val pads: Boolean = true,
    /** Tracks and vias. */
    val tracks: Boolean = true,
    /** Everything that is drawn, and zones. */
    val graphics: Boolean = true,
    /** Anywhere on a line, and where lines cross, not just the points of items. */
    val curves: Boolean = true,
    /** Where a line from the other end of the edited segment touches a circle or meets it at a right angle. */
    val contacts: Boolean = false,
    /** Lines through the sides and middles of items, and equal gaps between them. */
    val layout: Boolean = false,
    /** Where items count for [layout], as what is seen; null for the whole board. */
    val area: Box? = null,
    /** Whether the parts of footprints are arranged, and not the footprints. */
    val insideFootprints: Boolean = false,
) {
    companion object {
        /** For a point that keeps to the grid and to guides only. */
        val NONE: SnapTargets = SnapTargets(layers = LayerSet.NONE)
    }
}

/** Where the point is, and what goes for it there. */
data class SnapQuery(
    val at: Point,
    val range: SnapRange,
    val grid: SnapGrid? = null,
    val angles: SnapAngles? = null,
    val lines: SnapLines? = null,
    /** The rest of the item of which only one point is moved. */
    val own: OwnShape? = null,
    /** Where the point was that is moved, before it moved, and what the moved items are held by there. */
    val grip: DragOrigin? = null,
    /** Items whose lines go on past their ends, as the last few that were snapped to. */
    val extended: List<PlacedItem> = emptyList(),
    /** Points that are not snapped to. */
    val except: Set<Point> = emptySet(),
)

/** What a point has snapped to. */
class BoardSnap internal constructor(
    val result: SnapResult,
    /** The point of items that it is at, if any, and those items, the nearest to the cursor first. */
    val anchor: ItemAnchor?,
    val items: List<PlacedItem>,
    internal val angles: SnapAngles?,
) {
    val at: Point get() = result.at
}

/** What dragged items are held by: a point, and how that lies in their box. */
data class DragOrigin(val at: Point, val held: SnapSource.Held? = null)

/** Finds what a point on a board snaps to while the items [moving] are moved with it. One is made for each drag. */
class BoardSnapping(
    private val view: BoardView,
    moving: Collection<ItemKey> = emptyList(),
    private val targets: SnapTargets = SnapTargets(),
) {
    private val moving: Set<ItemKey> = moving.toSet() + view.board.run {
        val whole = moving.filter { it.part == ItemKey.Part.WHOLE }.mapNotNull { items.find(it.handle)?.id }
        withMembers(whole).map { ItemKey(it) }
    }
    private val moved: List<PlacedItem> = this.moving.sorted().mapNotNull(view::get)
    private val movedBox: Box? = moved.map { it.layoutBox }.reduceOrNull(Box::merged)

    /** Grids and drill maps, which are not on any layer. */
    private val loose = view.board.items.let { items ->
        buildList { items.forEach { handle, item -> if ((item is LocalGrid || item is DrillMap) && ItemKey(handle) !in moving) add(item) } }
    }
    private val grids = loose.filterIsInstance<LocalGrid>().filter { it.guidesCursor }
    private val layout by lazy { layoutScene() }

    /** What [query] snaps to, where [trial] says what is possible. What was snapped to [before] is held on to for a little longer. */
    fun snap(query: SnapQuery, before: BoardSnap? = null, trial: SnapTrial = SnapResolver.FREELY): BoardSnap {
        val at = query.at
        val range = query.range
        val held = before?.result?.accepted.orEmpty().filterTo(HashSet()) {
            it.kind != SnapId.Kind.ANGLE_BRANCH ||
                query.angles == before?.angles
        }
        val near = near(Box(at.x, at.y, at.x, at.y).inflated(range.release))
        val source = SnapSource(at, query.own?.leg, bounds = movedBox, grip = query.grip?.at, held = query.grip?.held)
        val grid = query.grid?.let { GridsOfBoard(it, grids, range.near) }
        val anchors = anchors(near, query, held)
        val candidates = buildList {
            query.angles?.let { addAll(it.candidates(at, range, grid)) }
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
            grid?.let { addAll(it.candidates(at, range)) }
        }.filter { (it.place as? SnapPlace.At)?.point !in query.except }
        val retained = before?.anchor?.let { anchorId(before.items, it) } ?: held.find { it.kind == SnapId.Kind.ANGLE_BRANCH }
        val result = SnapResolver(retained, held, trial = trial).resolve(at, candidates)
        val reached = anchors.find { it.candidate.id in result.accepted }
        return BoardSnap(result, reached?.anchor, reached?.items.orEmpty(), query.angles)
    }

    /**
     * Where the moved items are best held when they are dragged from [at]: the nearest of their places and corners, or if those
     * are farther than [cornerReach], the nearest point on their outline.
     */
    fun dragOrigin(at: Point, cornerReach: Int): DragOrigin {
        val anchors = moved.flatMap { item -> item.anchors(at, isSource = true).map { it to item } }
        fun nearest(isWanted: (ItemAnchor.Role) -> Boolean) =
            anchors.filter { isWanted(it.first.role) }.minByOrNull { it.first.at.squaredDistanceTo(at) }
        val corner = nearest { it != ItemAnchor.Role.OUTLINE }
        val outline = nearest { it == ItemAnchor.Role.OUTLINE }
        val isOnOutline = outline != null &&
            (
                corner == null ||
                    (corner.first.at.distanceTo(at) > cornerReach && outline.first.at.distanceTo(at) < corner.first.at.distanceTo(at))
                )
        val (anchor, item) = (if (isOnOutline) outline else corner) ?: return DragOrigin(at)
        val isPad =
            anchor.role == ItemAnchor.Role.ORIGIN &&
                (item is PadItem || (item as? FootprintItem)?.pads.orEmpty().any { it.placed.at == anchor.at })
        return DragOrigin(anchor.at, if (isPad) SnapSource.Held.Anchor else movedBox?.heldAt(anchor.at))
    }

    /** The place of the pad that is nearest to [at] of those that cover it, or [at] itself. */
    fun padAt(at: Point): Point = view.at(
        at,
        layers = targets.layers,
    ).filterIsInstance<PadItem>().map { it.placed.at }.minByOrNull { it.squaredDistanceTo(at) } ?: at

    /** All in [area] that may be snapped to: whole footprints and their parts, each once. */
    private fun near(area: Box): List<PlacedItem> {
        val found = HashMap<ItemKey, PlacedItem>()
        for (layer in targets.layers) {
            view.forEach(layer, area) { if (isTarget(it)) found[it.key] = it }
            view.forEachFootprint(layer, area) { if (isTarget(it)) found[it.key] = it }
        }
        return found.values.sortedBy { it.key }
    }

    private fun isTarget(item: PlacedItem): Boolean = when {
        item.key in moving || ItemKey(item.key.handle) in moving -> false
        item is FootprintItem -> !targets.insideFootprints
        !targets.insideFootprints && item.footprint?.privateLayers?.let { item.layers.any { layer -> layer in it } } == true -> false
        item is PadItem -> targets.pads
        item is TrackItem || item is ViaItem -> targets.tracks
        else -> targets.graphics && (item as? DrawnItem)?.isVisible != false
    }

    private class Reached(val anchor: ItemAnchor, val items: List<PlacedItem>, val candidate: SnapCandidate)

    /** The points of the items [near] the cursor that it catches, those at one place taken together. */
    private fun anchors(near: List<PlacedItem>, query: SnapQuery, held: Set<SnapId>): List<Reached> {
        val at = query.at
        val places = LinkedHashMap<Point, MutableList<Pair<ItemAnchor, PlacedItem?>>>()
        fun offer(anchor: ItemAnchor, item: PlacedItem?) {
            if (anchor.isTarget &&
                anchor.at.distanceTo(at) <= query.range.release
            ) {
                places.getOrPut(anchor.at, ::ArrayList) += anchor to item
            }
        }
        for (item in near) item.anchors(at).forEach { offer(it, item) }
        if (targets.layers != LayerSet.NONE) for (item in loose) item.anchors(at).forEach { offer(it, null) }
        return places.values.mapNotNull { found ->
            val items = found.mapNotNull { it.second }.distinct().sortedBy {
                it.curve()?.nearestOnLine(at)?.squaredDistanceTo(at)
                    ?: Long.MAX_VALUE
            }
            val anchor = found.first().first
            val id = anchorId(items, anchor)
            val distance = anchor.at.distanceTo(at)
            if (distance > (if (id in held) query.range.release else query.range.catch)) return@mapNotNull null
            Reached(anchor, items, SnapCandidate(id, Tier.OBJECT, Nature.ANCHOR, SnapPlace.At(anchor.at), distance / query.range.scale))
        } + extendedCenters(query)
    }

    private fun anchorId(items: List<PlacedItem>, anchor: ItemAnchor): SnapId {
        val place = SnapId.of(SnapId.Kind.ANCHOR, anchor.at)
        return if (items.isEmpty()) place else SnapId.together(SnapId.Kind.ANCHOR, items.map { it.item.id } + place.target)
    }

    private fun paths(near: List<PlacedItem>, query: SnapQuery): List<SnapPath> =
        near.mapNotNull { item -> item.curve()?.let { SnapPath(SnapId(SnapId.Kind.ITEM, item.item.id), it) } } +
            extended(query).flatMap(::extensions) + query.own?.paths.orEmpty()

    /** The extended items that are still there, as they are now. */
    private fun extended(query: SnapQuery) = query.extended.mapNotNull { item ->
        view[item.key]?.takeIf { it.item.id == item.item.id && isTarget(it) }
    }

    /** The centres of extended items, which are snapped to from anywhere, but after points of what is near. */
    private fun extendedCenters(query: SnapQuery): List<Reached> = extended(query).mapNotNull { item ->
        val center = when (val figure = item.figure) {
            is Figure.Arc -> figure.center
            is Figure.Circle -> figure.center
            is Figure.Rectangle -> figure.box.center
            is Figure.Ellipse -> figure.center
            else -> (item.item as? BoardPicture)?.at
        }
        val distance = center?.distanceTo(query.at)?.takeIf { it <= query.range.catch } ?: return@mapNotNull null
        val id = SnapId(SnapId.Kind.CONSTRUCTED_ANCHOR, item.item.id)
        val candidate = SnapCandidate(id, Tier.OBJECT, Nature.CONSTRUCTED_POINT, SnapPlace.At(center), distance / query.range.scale)
        Reached(ItemAnchor(center, ItemAnchor.Role.ORIGIN), listOf(item), candidate)
    }

    /** How the lines of an item go on past their ends. */
    private fun extensions(item: PlacedItem): List<SnapPath> {
        val id = SnapId(SnapId.Kind.CONSTRUCTION, item.item.id)
        return when (val figure = item.figure) {
            is Figure.Segment -> listOf(
                SnapPath(id, Ray(figure.start, figure.start * 2 - figure.end), isExtension = true),
                SnapPath(id.copy(branch = 1), Ray(figure.end, figure.end * 2 - figure.start), isExtension = true),
            )
            is Figure.Arc -> listOf(SnapPath(id, Arc(figure.start, figure.center * 2 - figure.mid, figure.end, 0), isExtension = true))
            else -> emptyList()
        }
    }

    private fun layoutScene(): SnapScene {
        val items = near(targets.area ?: view.box)
        val held = this.moving.map { it.handle }.toSet()
        val arranged = items.filter { item ->
            when {
                targets.insideFootprints -> true
                item is FootprintItem -> item.key.handle !in held
                else -> item.parent == null
            }
        }
        val pads = arranged.flatMap { if (it is FootprintItem) it.pads.filter(::isTarget) else listOfNotNull(it as? PadItem) }
        return SnapScene(
            emptyList(),
            arranged.map { SnapBounds(SnapId(SnapId.Kind.ITEM, it.item.id), it.layoutBox, it.parentId) },
            pads.map { SnapPoint(SnapId(SnapId.Kind.ANCHOR, it.item.id), it.placed.at, it.parentId) },
        )
    }

    private companion object {
        val PlacedItem.parentId: Uuid? get() = parent?.item?.id

        /** What an item takes up when items are arranged: footprints without their texts. */
        val PlacedItem.layoutBox: Box get() = if (this is FootprintItem) form.boxWithoutTexts else box

        val PlacedItem.figure: Figure? get() = (item as? BoardShape)?.figure

        /** The line of an item that has just one. */
        fun PlacedItem.curve(): Curve? = when (val item = item) {
            is BoardShape -> item.figure.curve()
            is TrackArc -> Arc(item.start, item.mid, item.end, 0)
            is BoardPicture -> ((this as DrawnItem).form as PictureForm).box
            else -> (this as? TrackItem)?.let { Segment(it.item.start, it.item.end) }
        }
    }
}
