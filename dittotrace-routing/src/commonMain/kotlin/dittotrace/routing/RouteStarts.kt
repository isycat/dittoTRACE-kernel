package dittotrace.routing

import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Point
import dittotrace.model.Layer

/** Starts a single track at [at] on [layer], perhaps on [item]. Gives why it can not, or null. */
fun Router.startTrack(at: Point, item: RoutedItem?, layer: Layer, sizes: RouteSizes): RouteRefusal? {
    stop()
    val number = numbers.number(layer)
    refusal(at, number)?.let { return it }
    if (!settings.allowsViolations && !hasRoom(at, item, number, sizes)) return RouteRefusal.TOO_CLOSE
    val placer = LinePlacer(world, settings, sizes)
    placer.switchLayer(number)
    this.sizes = sizes
    return begin(placer, at, item)
}

/** Starts a differential pair at [at] on [item], a pad, a via or a track of one of its nets. Gives why it can not, or null. */
fun Router.startPair(at: Point, item: RoutedItem?, layer: Layer, sizes: RouteSizes): RouteRefusal? {
    stop()
    val number = numbers.number(layer)
    val isTooNarrow = !settings.allowsViolations && sizes.pairGap < sizes.leastClearance
    val refusal = if (isTooNarrow) RouteRefusal.GAP_TOO_NARROW else refusal(at, number)
    if (item == null || refusal != null) return refusal ?: RouteRefusal.NOTHING_THERE
    val placer = PairPlacer(world, settings, sizes)
    placer.switchLayer(number)
    this.sizes = sizes
    return if (begin(placer, at, item) == null) null else RouteRefusal.NO_PARTNER
}

/** Starts to make the track or the pair of [item] longer from [at] on. Gives why it can not, or null. */
fun Router.startTuning(at: Point, item: RoutedItem?, mode: TuneMode, settings: MeanderSettings): RouteRefusal? {
    stop()
    val piece = item as? LinkedItem ?: return RouteRefusal.NOTHING_THERE
    val meter = PathMeter(book, numbers)
    val refusal = when {
        mode != TuneMode.TRACK && world.pairOf(piece) == null -> RouteRefusal.NO_PARTNER
        settings.isInTime && meter.lengthForDelay(1, piece.layers.start, meter.profile(piece.net)) == null -> RouteRefusal.NO_DELAYS
        else -> null
    }
    return refusal ?: begin(Tuner(world, meter, mode, settings), at, item)
}

/**
 * Starts to move the tracks of [others] away from the track of [item]: from the part of it that is between [at] and where the
 * route is moved to. Gives why it can not, or null.
 */
fun Router.startSpreading(at: Point, item: RoutedItem?, others: List<RoutedItem>): RouteRefusal? {
    stop()
    if (item == null) return RouteRefusal.NOTHING_THERE
    return begin(TrackSpreader(world, settings, others.filterIsInstance<LinkedItem>()), at, item)
}

/**
 * Starts to drag [items], held at [at]: tracks and vias, or whole footprints and pads by themselves with whatever else is to
 * move along. Tracks turn by any angle where [isFree]. With [asBlock] all of the items keep their form. Gives why that can not be, or null.
 */
fun Router.startDrag(at: Point, items: List<PlacedItem>, isFree: Boolean = settings.isFreeAngle, asBlock: Boolean = false): RouteRefusal? {
    stop()
    val pieces = items.flatMap { item -> if (item is FootprintItem) item.parts else listOf(item) }.flatMap(world::itemsOf)
    if (pieces.isEmpty()) return RouteRefusal.NOTHING_THERE
    val tracks = pieces.filter { it.isOf(Kinds.TRACK) }
    val new = when {
        asBlock || pieces.any { it is Solid } -> BlockDrag(world, settings, isFree)
        tracks.size > 1 || (
            settings.keepsPairsTogether && tracks.any {
                rules.coupledNet(it.net) != null
            }
            ) -> MultiDrag(world, settings)
        else -> TrackDrag(world, settings, isFree)
    }
    if (!new.start(at, pieces)) return RouteRefusal.NOT_POSSIBLE
    drag = new
    dragged = items.filterTo(HashSet()) { it is FootprintItem }
    return null
}

private fun Router.begin(placer: Placement, at: Point, item: RoutedItem?): RouteRefusal? {
    if (!placer.start(at, item)) return RouteRefusal.NOT_POSSIBLE
    placement = placer
    return null
}
