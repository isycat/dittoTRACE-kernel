package dittotrace.board.checks

import dittotrace.board.CURVE_ERROR
import dittotrace.board.Net
import dittotrace.board.connectivity.Node
import dittotrace.board.find
import dittotrace.board.length
import dittotrace.board.lengths.EqualNet
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.Constraint
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Limits
import dittotrace.board.rules.Rule
import dittotrace.board.rules.partner
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.drawing.addTo
import dittotrace.geometry.AreaIndex
import dittotrace.geometry.BoxTree
import dittotrace.geometry.Contact
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.JoinedSets
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.collides
import dittotrace.geometry.simplify
import dittotrace.geometry.subtract
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.matchesWildcards
import kotlin.math.abs

/** The lengths of nets and of chains of them, how they differ, and how many vias they have. */
internal object LengthCheck : BoardWideCheck() {
    override val finds = listOf(BoardCheck.LENGTH, BoardCheck.SKEW, BoardCheck.VIA_COUNT, BoardCheck.STUB_LENGTH)

    override val kinds = listOf(
        ConstraintKind.LENGTH,
        ConstraintKind.CHAIN_LENGTH,
        ConstraintKind.STUB_LENGTH,
        ConstraintKind.SKEW,
        ConstraintKind.VIA_COUNT,
    )

    override fun isNeeded(scope: CheckScope): Boolean = kinds.any(scope.book::has)

    override fun isTouchedBy(item: PlacedItem): Boolean = item !is DrawnItem

    /** What is measured under [name]. */
    private class Measured(val name: String, val items: List<PlacedItem>, val length: Double, val delay: Double) {
        fun amount(isTime: Boolean) = if (isTime) delay else length
    }

    override fun check(desk: Desk) {
        for ((rule, routes) in desk.scope.routes.byRule) {
            val nets = routes.map { Measured(desk.scope.facts.netName(it.net), it.items, it.length.total, it.length.delay) }
            for (constraint in rule.constraints) check(rule, constraint, routes, nets, desk)
        }
    }

    private fun check(rule: Rule, constraint: Constraint, routes: List<NetRoute>, nets: List<Measured>, desk: Desk) {
        if (rule.equalClass.isNotEmpty()) return checkEqual(rule, constraint, routes, desk)
        when (constraint.kind) {
            ConstraintKind.LENGTH -> checkLengths(rule, constraint, nets, desk)
            ConstraintKind.CHAIN_LENGTH -> checkLengths(rule, constraint, chains(routes, desk.scope), desk)
            ConstraintKind.SKEW -> {
                val groups =
                    if (constraint.isWithinPairs) pairs(routes, desk.scope).map { (a, b) -> listOf(nets[a], nets[b]) } else listOf(nets)
                for (group in groups) checkSkews(rule, constraint, group, desk)
            }
            ConstraintKind.VIA_COUNT -> checkVias(rule, constraint, routes, desk)
            ConstraintKind.STUB_LENGTH -> checkStubs(rule, constraint, routes, desk)
            else -> Unit
        }
    }

    private fun checkLengths(rule: Rule, constraint: Constraint, all: List<Measured>, desk: Desk) {
        for (measured in all) {
            val amount = measured.amount(constraint.isTime)
            val (what, limit) = constraint.limits.broken(amount) ?: continue
            val (shownLimit, shownActual) = measures(limit, amount, constraint.isTime)
            val detail = "${rule.title} $what length $shownLimit; actual $shownActual"
            desk.report(BoardCheck.LENGTH, measured.items, measured.place, measured.items.first().mainLayer, detail, rule)
        }
    }

    private val Measured.place: Place get() = Place(items.first().place)

    /** The limit that [amount] is beyond, and what that is called. */
    private fun Limits.broken(amount: Double): Pair<String, Int>? {
        val least = least
        val most = most
        return when {
            least != null && amount < least -> "min" to least
            most != null && amount > most -> "max" to most
            else -> null
        }
    }

    /** The lengths of chains of nets, from end to end where there is one way between these. */
    private fun chains(routes: List<NetRoute>, scope: CheckScope): List<Measured> {
        val byChain = routes.groupBy { scope.board.nets[it.net].chain }.filterKeys { it.isNotEmpty() }
        return byChain.keys.sorted().map { chain ->
            val own = byChain.getValue(chain)
            val items = own.flatMap { it.items }.sortedBy { it.item.id }
            val way = scope.routes.chain(chain)
            if (way.isWhole) return@map Measured(chain, items, way.length, way.delay)
            val parts = scope.routes.bridging(chain)
            Measured(chain, items, own.sumOf { it.length.total } + parts.total, own.sumOf { it.length.delay } + parts.delay)
        }
    }

    /** The places in [routes] of nets that are pairs. */
    private fun pairs(routes: List<NetRoute>, scope: CheckScope): List<Pair<Int, Int>> {
        val places = HashMap<Int, Int>()
        routes.forEachIndexed { i, route -> places[route.net] = i }
        val pairs = ArrayList<Pair<Int, Int>>()
        for (net in places.keys.sorted()) {
            val partner = scope.facts.partner(net) ?: continue
            if (net in places && partner in places && partner != net) pairs += places.getValue(net) to checkNotNull(places.remove(partner))
        }
        return pairs
    }

    /** One fault for all nets of a class that are to be equally long, or for each pair of them. Those that aren't routed yet don't count. */
    private fun checkEqual(rule: Rule, constraint: Constraint, routes: List<NetRoute>, desk: Desk) {
        val scope = desk.scope
        val most = constraint.limits.most ?: return
        val whole = routes.filter { scope.routes.isWhole(it.net, constraint) }
        val groups = if (constraint.isWithinPairs) pairs(whole, scope).map { (a, b) -> listOf(whole[a], whole[b]) } else listOf(whole)
        for (group in groups) {
            val amounts = group.map { it to scope.routes.amountOf(it, constraint) }
            val (longest, target) = amounts.maxByOrNull { it.second } ?: continue
            val (shortest, least) = amounts.minBy { it.second }
            val apart = target - least
            if (apart.rounded() <= most) continue
            val (shownLimit, shownActual) = measures(most, apart, constraint.isTime)
            val detail = "${rule.title} max skew $shownLimit; actual $shownActual"
            // What differs is best seen at the longest track of each.
            val items = listOf(shortest, longest).map { route -> route.items.maxBy { (it as? TrackItem)?.item?.length ?: -1.0 } }
            fun net(route: NetRoute, amount: Double) = EqualNet(route.net, scope.board.nets.name(route.net), amount)
            val unequal = Violation.Unequal(
                rule.equalClass,
                most,
                net(longest, target),
                net(shortest, least),
                constraint.isTime,
                constraint.isWithinPairs,
            )
            desk.report(BoardCheck.SKEW, items, Place(items.first().place), items.first().mainLayer, detail, rule, unequal = unequal)
        }
    }

    private fun checkSkews(rule: Rule, constraint: Constraint, all: List<Measured>, desk: Desk) {
        val isTime = constraint.isTime
        val longest = all.maxByOrNull { it.amount(isTime) } ?: return
        val target = longest.amount(isTime)
        for (measured in all) {
            val skew = (measured.amount(isTime) - target).rounded()
            val least = constraint.limits.least
            val most = constraint.limits.most
            val (what, limit) = when {
                most != null && abs(skew) > most -> "max" to most
                least != null && measured !== longest && abs(skew) < least -> "min" to least
                else -> continue
            }
            val detail = "${rule.title} $what skew ${measure(limit.toDouble(), isTime)}; actual ${measure(skew.toDouble(), isTime)}; " +
                "target net length ${measure(target, isTime)} (from ${longest.name}); actual ${measure(measured.amount(isTime), isTime)}"
            desk.report(BoardCheck.SKEW, measured.items.takeLast(1), measured.place, measured.items.first().mainLayer, detail, rule)
        }
    }

    private fun checkVias(rule: Rule, constraint: Constraint, routes: List<NetRoute>, desk: Desk) {
        for (route in routes) {
            val count = route.length.viaCount
            val (what, limit) = constraint.limits.broken(count.toDouble()) ?: continue
            val amount = if (what == "max") "many" else "few"
            val message = "Too $amount vias on a connection (${rule.title} $what count $limit; actual $count)"
            val first = route.items.first()
            desk.report(BoardCheck.VIA_COUNT, route.items.takeLast(1), Place(first.place), first.mainLayer, rule = rule, message = message)
        }
    }

    private fun checkStubs(rule: Rule, constraint: Constraint, routes: List<NetRoute>, desk: Desk) {
        val scope = desk.scope
        val isTime = constraint.isTime
        val ofChains = routes.filter { scope.board.nets[it.net].chain.isNotEmpty() }
        val whole = ofChains.map { scope.board.nets[it.net].chain }.distinct().filter { scope.routes.chain(it).isWhole }
        for (chain in whole) {
            for (stub in scope.routes.chain(chain).stubs) {
                val amount = if (isTime) stub.delay else stub.length
                if (constraint.limits.broken(amount) == null) continue
                val message = "Stub length (${measure(amount, isTime)}) out of range for net chain '$chain'."
                desk.report(BoardCheck.STUB_LENGTH, stub.items, Place(stub.at), stub.layer, rule = rule, message = message)
            }
        }
        for (route in ofChains) {
            val net = scope.board.nets[route.net]
            val amount = if (isTime) route.length.delay else route.length.total
            if (net.chain in whole || isOnTrunk(route.net, scope) || constraint.limits.broken(amount) == null) continue
            val message = "Stub length (${measure(amount, isTime)}) out of range for net chain '${net.chain}' on net '${net.name}'."
            val first = route.items.first()
            desk.report(BoardCheck.STUB_LENGTH, route.items, Place(first.place), first.mainLayer, rule = rule, message = message)
        }
    }

    /** Whether one of the ends of the chain that [net] is of is on it. */
    private fun isOnTrunk(net: Int, scope: CheckScope): Boolean {
        val ends = scope.board.nets[net].let { listOfNotNull(it.firstEnd, it.lastEnd) }
        return scope.connectivity.wiring(net).clusters.any { cluster ->
            cluster.nodes.any { node -> node is Node.PadNode && node.pad.pad.id in ends }
        }
    }
}

/** Chains of nets that have no copper to return along on the layer that a rule names. */
internal object ReturnPathCheck : BoardWideCheck() {
    override val finds = listOf(BoardCheck.RETURN_PATH)

    override val kinds = listOf(ConstraintKind.RETURN_PATH)

    override fun isNeeded(scope: CheckScope): Boolean = scope.book.has(ConstraintKind.RETURN_PATH)

    override fun isTouchedBy(item: PlacedItem): Boolean = item !is DrawnItem

    /** A part of [track] with nothing on the other layer. */
    private class Bare(val track: TrackItem, val area: AreaIndex)

    override fun check(desk: Desk) {
        for ((rule, routes) in desk.scope.routes.byRule) {
            for (constraint in rule.constraints) if (constraint.kind == ConstraintKind.RETURN_PATH) check(rule, constraint, routes, desk)
        }
    }

    private fun check(rule: Rule, constraint: Constraint, routes: List<NetRoute>, desk: Desk) {
        val scope = desk.scope
        val layer = scope.board.layers.find(constraint.returnLayer) ?: Layer.ofFileName(constraint.returnLayer)
        if (!layer.isOnBoard) return
        val copper = references(scope, layer, constraint.returnNet)
        val boxes = BoxTree.of(copper.map { it.box })
        val byChain = routes.groupBy { scope.board.nets[it.net].chain }.filterKeys { it.isNotEmpty() }
        val net = if (constraint.returnNet.isEmpty()) "" else " (net '${constraint.returnNet}')"
        for (chain in byChain.keys.sorted()) {
            val tracks = byChain.getValue(chain).flatMap { it.items }.filterIsInstance<TrackItem>().sortedBy { it.item.id }
            val bare = tracks.flatMap { track -> bareParts(track, copper, boxes) }
            val message = "Net chain '$chain' has no copper return path on reference layer '${constraint.returnLayer}'.$net"
            for (group in groups(bare)) {
                val place = Place(group.map { it.area.box }.reduce { a, b -> a.merged(b) }.center)
                val items = group.map { it.track }.distinct()
                desk.report(BoardCheck.RETURN_PATH, items, place, items.first().item.layer, rule = rule, message = message)
            }
        }
    }

    /** The copper on [layer] that currents can return along. A zone that is not filled counts whole. */
    private fun references(scope: CheckScope, layer: Layer, net: String): List<AreaIndex> = scope.facts.zones.mapNotNull { zone ->
        val isWanted = layer in zone.layers && zone.item.rule == null &&
            (net.isEmpty() || matchesWildcards(net, scope.facts.netName(zone.net), ignoreCase = true))
        val fill = if (isWanted) scope.fill(zone, layer) else null
        if (!isWanted) null else fill?.takeIf { it.area.outlineCount > 0 } ?: AreaIndex(zone.outline)
    }

    private fun bareParts(track: TrackItem, copper: List<AreaIndex>, boxes: BoxTree): List<Bare> {
        val shape = track.shape(track.item.layer)
        val near = ArrayList<AreaIndex>()
        boxes.forEach(track.box) { near += copper[it] }
        if (near.any { it.holds(shape) }) return emptyList()
        val rest = PolygonSet()
        track.addTo(rest, track.item.layer, 0, CURVE_ERROR, ErrorSide.INSIDE)
        for (area in near) if (area.meets(shape)) rest.subtract(area.area)
        rest.simplify()
        return rest.polygons.map { Bare(track, AreaIndex(PolygonSet(mutableListOf(it)))) }
    }

    /** Those of [bare] together that touch. */
    private fun groups(bare: List<Bare>): List<List<Bare>> {
        val sets = JoinedSets(bare.size)
        val tree = BoxTree.of(bare.map { it.area.box })
        val contact = Contact()
        for (i in bare.indices) {
            tree.forEach(bare[i].area.box.inflated(1)) { j ->
                if (j > i && sets.find(i) != sets.find(j) && bare[i].area.collides(bare[j].area, 2, contact)) sets.join(i, j)
            }
        }
        return bare.indices.groupBy(sets::find).values.map { group -> group.map(bare::get) }
    }
}

/** Chains of nets that are tuned to different things. */
internal object ChainProfileCheck : BoardWideCheck() {
    override val finds = listOf(BoardCheck.NET_CHAIN_TUNING_PROFILES)

    override fun isTouchedBy(item: PlacedItem): Boolean = false

    override fun check(desk: Desk) {
        val nets = desk.scope.board.nets
        val profiles = LinkedHashMap<String, HashSet<String>>()
        for (net in nets.table.handles) {
            val chain = nets[net].chain
            if (chain.isNotEmpty()) profiles.getOrPut(chain) { HashSet() } += desk.scope.facts.netClass(net).values.tuningProfile
        }
        for ((chain, names) in profiles) {
            if (names.size == 1) continue
            val message = "Net chain $chain nets have multiple tuning profiles assigned"
            desk.report(BoardCheck.NET_CHAIN_TUNING_PROFILES, emptyList(), Place(Point.ZERO), message = message)
        }
    }
}
