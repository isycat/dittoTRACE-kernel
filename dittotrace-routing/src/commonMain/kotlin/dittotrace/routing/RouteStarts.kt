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
    val placer = if (narrowsAtPads(item)) NeckPlacer(world, settings, sizes) else LinePlacer(world, settings, sizes)
    placer.switchLayer(number)
    this.sizes = sizes
    return begin(placer, at, item)
}

/** Whether a track from [item] is narrow at small pads, which the class of its net says, or else the settings. */
private fun Router.narrowsAtPads(item: RoutedItem?): Boolean =
    item?.net?.takeIf { it > 0 }?.let { book.facts.netClass(it).values.narrowsAtPads } ?: settings.narrowsAtPads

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

/**
 * Starts several tracks at once on [layer], one on each of [starts]. They stay beside each other with [gap] between them, or as near as
 * the rules allow. Gives why they can not, or null.
 */
fun Router.startSeveral(starts: List<BundleStart>, layer: Layer, gap: Int? = null): RouteRefusal? {
    stop()
    val number = numbers.number(layer)
    if (starts.distinctBy { it.at }.size < 2) return RouteRefusal.NOTHING_THERE
    starts.firstNotNullOfOrNull { startRefusal(it, number) }?.let { return it }
    val placer = BundlePlacer(world, settings, starts)
    placer.switchLayer(number)
    placer.gap = gap
    sizes = starts.first().sizes
    return begin(placer, placer.start, null)
}

private fun Router.startRefusal(start: BundleStart, layer: Int): RouteRefusal? {
    val isFree = settings.allowsViolations || hasRoom(start.at, start.item, layer, start.sizes)
    return refusal(start.at, layer) ?: if (isFree) null else RouteRefusal.TOO_CLOSE
}

/**
 * What tracks could start from on [layer] at [items]: the middles of pads and vias, and the loose ends of tracks. Each is of the size
 * that [choices] and the rules give it.
 */
fun Router.bundleStarts(items: List<PlacedItem>, layer: Layer, choices: SizeChoices = SizeChoices()): List<BundleStart> {
    val number = numbers.number(layer)
    val pieces = items.flatMap { item -> if (item is FootprintItem) item.parts else listOf(item) }.mapNotNull(::itemOf)
    return pieces.filter { it.isRoutable && number in it.layers }.flatMap { item ->
        val places = if (item is LinkedItem && item.isOf(Kinds.TRACK)) {
            (0..1).map(item::anchor).filter { world.joint(it, item)?.links?.size == 1 }
        } else {
            listOf(item.anchor(0))
        }
        places.map { BundleStart(it, item, sizes(choices, item, layer, it)) }
    }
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
    val isPaired = settings.keepsPairsTogether && tracks.any { rules.coupledNet(it.net) != null }
    val make = { settings: RoutingSettings ->
        when {
            asBlock || pieces.any { it is Solid } -> BlockDrag(world, settings, isFree)
            tracks.size > 1 || isPaired -> MultiDrag(world, settings)
            else -> TrackDrag(world, settings, isFree)
        }
    }
    val new = make(settings)
    if (!new.start(at, pieces)) return RouteRefusal.NOT_POSSIBLE
    drag = new
    grip = Router.Grip(at, pieces, make)
    dragged = items.filterTo(HashSet()) { it is FootprintItem }
    return null
}

private fun Router.begin(placer: Placement, at: Point, item: RoutedItem?): RouteRefusal? {
    if (!placer.start(at, item)) return RouteRefusal.NOT_POSSIBLE
    placement = placer
    return null
}
