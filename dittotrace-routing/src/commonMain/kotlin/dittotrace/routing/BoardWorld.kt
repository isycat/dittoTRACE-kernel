package dittotrace.routing

import dittotrace.board.Barcode
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.GeneratedTable
import dittotrace.board.Generator
import dittotrace.board.Pad
import dittotrace.board.PadStack
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.UnusedRings
import dittotrace.board.joints
import dittotrace.board.rules.largestClearance
import dittotrace.board.view.BarcodeForm
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.addTo
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.CornerMode
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.NoShape
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.collides
import dittotrace.geometry.simplify
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid

/** Makes what the router works with out of the things on a board. */
internal class BoardWorld(private val rules: BoardRoutingRules) {
    private val board get() = rules.book.facts.board
    private val numbers get() = rules.numbers

    /** What generators made, which nothing but its generator may change. */
    private val generated: Set<Uuid> by lazy(LazyThreadSafetyMode.NONE) { board.all<Generator>().flatMapTo(HashSet()) { it.members } }

    /** All that is on the board, or only what is in [area]. */
    fun world(cornerMode: CornerMode, area: Box? = null): World {
        val drawings = ArrayList<PlacedItem>()
        val zones = ArrayList<PlacedItem>()
        val footprints = ArrayList<FootprintItem>()
        val conductors = ArrayList<PlacedItem>()
        rules.book.facts.view.forEach { item ->
            when {
                item.parent != null || area?.intersects(item.box) == false -> Unit
                item is FootprintItem -> footprints += item
                item is TrackItem || item is ViaItem -> conductors += item
                item is ZoneItem -> zones += item
                else -> drawings += item
            }
        }
        val world = World(rules, cornerMode)
        world.largestClearance = rules.book.largestClearance() + BoardRoutingRules.LENIENCY
        world.addAll((drawings + zones + footprints + conductors).flatMap { routed(it, area) })
        footprints.flatMap { it.pads }.forEach { pad ->
            if (pad.item.role == Pad.Role.CASTELLATED) pad.hole?.let(world::addEdgeOpening)
        }
        world.addVirtualVias(world.allJoints)
        return world
    }

    /** All that stands for [item] and its parts, or for those parts that are in [area]. */
    fun routed(item: PlacedItem, area: Box? = null): List<RoutedItem> = when (item) {
        is FootprintItem -> partsOf(item, area)
        is TrackItem -> listOf(track(item))
        is ViaItem -> listOf(via(item))
        is PadItem -> pad(item)
        is ZoneItem -> area(item)
        is DrawnItem -> if (rules.mindsMask) drawing(item) + openings(item) else drawing(item)
    }

    fun partsIn(item: PlacedItem): List<PlacedItem> = if (item is FootprintItem) item.parts else listOf(item)

    private fun partsOf(footprint: FootprintItem, area: Box?): List<RoutedItem> {
        val parts = if (area == null) footprint.parts else footprint.parts.filter { area.intersects(it.box) }
        val order = listOf<(PlacedItem) -> Boolean>({ it is PadItem }, { it is ZoneItem }, { it is DrawnItem })
        return order.flatMap { isNext -> parts.filter(isNext).flatMap { routed(it) } }
    }

    private fun track(item: TrackItem): LinkedItem {
        val layers = LayerRange.of(numbers.number(item.item.layer))
        val track: LinkedItem = when (val on = item.item) {
            is TrackSegment -> RoutedSegment(dittotrace.geometry.Segment(on.start, on.end), on.width, layers, on.net, item, item)
            is TrackArc -> RoutedArc(Arc(on.start, on.mid, on.end, on.width), layers, on.net, item, item)
        }
        return track.withLock(item)
    }

    private fun via(item: ViaItem): LinkedItem {
        val via = item.item
        val layers = numbers.range(via.first, via.last)
        val drill = via.stack.drill
        val hasOneShape = via.stack.mode == PadStack.Mode.SAME || layers.isSingle ||
            (via.stack.mode == PadStack.Mode.FRONT_INNER_BACK && layers.start > 0 && layers.end < numbers.count - 1)
        val mode = when {
            hasOneShape -> ViaForm.Mode.SAME
            via.stack.mode == PadStack.Mode.FRONT_INNER_BACK -> ViaForm.Mode.FRONT_INNER_BACK
            else -> ViaForm.Mode.PER_LAYER
        }
        val form = ViaForm(
            when (mode) {
                ViaForm.Mode.SAME -> listOf(via.width(numbers.layer(layers.start)))
                ViaForm.Mode.FRONT_INNER_BACK ->
                    listOf(via.width(numbers.layer(layers.start)), via.width(PadStack.INNER), via.width(numbers.layer(layers.end)))
                ViaForm.Mode.PER_LAYER -> (layers.start..layers.end).map { via.width(numbers.layer(it)) }
            },
            via.drill,
            layers,
            mode,
            via.kind,
            if (drill == null) layers else numbers.range(drill.first, drill.last),
            joinsEndsOnly = via.stack.unusedRings == UnusedRings.ONLY_ENDS,
            isFree = via.isFree,
        )
        return RoutedVia(via.at, form, via.net, item, item).withLock(item)
    }

    private fun LinkedItem.withLock(item: PlacedItem): LinkedItem {
        if (item.item.isLocked || item.item.id in generated) mark(Marks.LOCKED)
        return this
    }

    private fun pad(item: PadItem): List<Solid> {
        val pad = item.item
        val copper = numbers.all.let { all -> (all.start..all.end).filter { numbers.layer(it) in pad.layers } }
        val isThrough = pad.kind == Pad.Kind.PLATED_HOLE || pad.kind == Pad.Kind.HOLE
        if (copper.isEmpty() && (!isThrough || pad.stack.drill == null)) return emptyList()
        val layers = if (isThrough) numbers.all else LayerRange.of(copper.first())
        val hasInner = numbers.count > 2
        return when (pad.stack.mode) {
            PadStack.Mode.SAME -> listOfNotNull(solid(item, Layer.FRONT_COPPER, layers))

            PadStack.Mode.FRONT_INNER_BACK -> listOfNotNull(
                solid(item, Layer.FRONT_COPPER, LayerRange.of(0)),
                if (hasInner) solid(item, PadStack.INNER, LayerRange.of(1, numbers.count - 2)) else null,
                solid(item, Layer.BACK_COPPER, LayerRange.of(numbers.count - 1)),
            )

            PadStack.Mode.PER_LAYER -> pad.stack.shapes.keys.mapNotNull { layer ->
                if (layer in board.layers.enabled) solid(item, layer, LayerRange.of(numbers.number(layer))) else null
            }
        }
    }

    private fun solid(item: PadItem, layer: Layer, layers: LayerRange): Solid? {
        val pad = item.item
        val placed = item.placed
        val shape = when (val whole = placed.shape(layer)) {
            is CompoundShape -> placed.area(layer, 0, FINE_ERROR, ErrorSide.OUTSIDE).polygons.firstOrNull()?.let {
                SimplePolygon(it.outline)
            }
            else -> whole
        } ?: return null
        return Solid(
            placed.at,
            shape,
            layers,
            pad.net,
            item,
            offset = placed.center(layer) - placed.at,
            rotation = placed.angle,
            lengthInPackage = pad.lengthInPart,
            delayInPackage = pad.delayInPart,
            isRoutable = pad.kind != Pad.Kind.HOLE,
            isFreePad = pad.pinType == "free" && board.nets.name(pad.net).substringAfterLast('/').startsWith("unconnected-("),
            holeShape = placed.hole,
            holeLayers = numbers.all,
            isUnplated = pad.kind == Pad.Kind.HOLE && pad.stack.drill?.isSlot == true,
        )
    }

    /** Areas that keep things out, as triangles. */
    private fun area(item: ZoneItem): List<Solid> {
        if (item.item.rule?.forbidsAnything != true) return emptyList()
        val triangles = item.outline.triangles.flatMap { mesh -> mesh.indices.map { mesh[it] } }
        return copperOf(item).flatMap { layer ->
            triangles.map { triangle ->
                val outline = Polyline(listOf(triangle.a, triangle.b, triangle.c), closed = true)
                Solid(
                    triangle.a,
                    SimplePolygon(outline),
                    LayerRange.of(numbers.number(layer)),
                    NoNet.NEVER,
                    item,
                    isRoutable = false,
                    isPart = true,
                )
            }
        }
    }

    private fun copperOf(item: PlacedItem): List<Layer> = (item.layers and board.layers.enabled and LayerSet.ALL_COPPER).toList()

    private fun drawing(item: DrawnItem): List<Solid> = when (val drawn = item.item) {
        is BoardShape -> graphic(item, drawn.layer, drawn.joints, drawn.net)
        is BoardTextBox -> graphic(item, drawn.layer, emptyList(), NoNet.NEVER)
        is BoardText, is Dimension, is BoardTable, is GeneratedTable -> if (item.isVisible) {
            copperOf(item).flatMap {
                areasOf(item, it)
            }
        } else {
            emptyList()
        }
        is Barcode -> copperOf(item).flatMap { layer -> solidsOf((item.form as BarcodeForm).hull(0), item, layer) }
        else -> emptyList()
    }

    /** Where [item] leaves the solder mask open: what one net has bare there no other net may join. */
    private fun openings(item: DrawnItem): List<Solid> = BoardRoutingRules.SIDES.flatMap { (copper, mask) ->
        if (item.item !is BoardShape || !with(rules) { item.isOpenIn(mask) }) return@flatMap emptyList()
        val shape = item.form.shape
        val bared = HashSet<Int>()
        rules.book.facts.view.forEach(copper, item.box) { other ->
            val isBare = other !== item && other.net > 0 && other.net !in bared && other !is DrawnItem
            if (isBare && other.shape(copper)?.collides(shape, 0) == true) bared += other.net
        }
        partsOf(shape).map {
            val net = bared.singleOrNull() ?: NoNet.NEVER
            Solid(it.box.center, it, LayerRange.of(numbers.number(copper)), net, item, isRoutable = false, isPart = true)
        }
    }

    private fun areasOf(item: DrawnItem, layer: Layer): List<Solid> {
        val area = PolygonSet()
        item.addTo(area, layer, 0, FINE_ERROR, ErrorSide.OUTSIDE)
        area.simplify()
        return solidsOf(area, item, layer)
    }

    private fun solidsOf(area: PolygonSet, item: PlacedItem, layer: Layer): List<Solid> = area.polygons.map {
        Solid(
            it.outline.box.center,
            SimplePolygon(it.outline),
            LayerRange.of(numbers.number(layer)),
            NoNet.NEVER,
            item,
            isRoutable = false,
        )
    }

    private fun graphic(item: DrawnItem, layer: Layer, joints: List<Point>, net: Int): List<Solid> {
        val isEdge = layer == Layer.EDGE_CUTS || layer == Layer.MARGIN
        if (!isEdge && copperOf(item).isEmpty()) return emptyList()
        val shapes = partsOf(item.form.shape)
        return shapes.map { shape ->
            Solid(
                joints.firstOrNull() ?: shape.box.center,
                if (layer == Layer.EDGE_CUTS) shape.asThin() else shape,
                if (isEdge) numbers.all else LayerRange.of(numbers.number(layer)),
                if (isEdge && net <= 0) NoNet.NEVER else net,
                item,
                joints,
                isRoutable = !isEdge,
                isPart = shapes.size > 1,
                isEdge = layer == Layer.EDGE_CUTS,
            )
        }
    }

    private fun partsOf(shape: Shape): List<Shape> = when (shape) {
        is CompoundShape -> shape.parts.flatMap(::partsOf)
        is NoShape -> emptyList()
        else -> listOf(shape)
    }

    /** The edge is as fine as the line that cuts the board. */
    private fun Shape.asThin(): Shape = when (this) {
        is ThickSegment -> ThickSegment(segment, 0)
        is Arc -> withWidth(0)
        else -> this
    }

    companion object {
        private const val FINE_ERROR = 5_000
    }
}
