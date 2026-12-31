package dittotrace.autorouting

/** Finds ways for what a net misses. One thread uses it at a time. */
internal class NetRouter(
    private val ground: Ground,
    private val costs: Costs,
    private val distances: Distances,
    private val memory: SearchMemory = SearchMemory(),
) {
    private val company = Company(ground, memory.company)
    val search = PathSearch(ground, costs, company, memory)
    val stamps = Stamps(ground, distances)
    private val whole = ground.lattice.whole

    /** How far apart areas are so that what is laid in one does not matter in the other. */
    val gap = (distances.largest / ground.lattice.pitch).toInt() + 2

    /** Another one that does the same on [ground]. It has the same memory, so only one of the two is to be used at a time. */
    fun on(ground: Ground) = NetRouter(ground, costs, distances, memory)

    /** Another one on the same ground that goes by other [costs], with the same memory too. */
    fun with(costs: Costs) = NetRouter(ground, costs, distances, memory)

    /** The links of [plan] as a job sees them. */
    class State(val plan: NetPlan, val links: MutableList<Link>) {
        val groups = plan.groups(links)

        fun linksOf(group: Int): List<Link> = links.filter { groups.of(plan.parts.size + it.number) == group }

        fun add(link: Link) {
            links += link
            groups.add(link)
        }

        /** The vias of the plan for tracks to change layers at that have tracks on one layer only, by their numbers, with that layer. */
        fun halfUsed(layerSize: Int): Map<Int, Int> {
            if (plan.parts.none { it.isHint }) return emptyMap()
            val layers = HashMap<Int, MutableSet<Int>>()
            for (link in links) {
                for ((piece, place) in listOf(link.from to link.places.first(), link.to to link.places.last())) {
                    if (plan.parts.getOrNull(piece)?.isHint == true) layers.getOrPut(piece, ::HashSet) += place / layerSize
                }
            }
            return layers.filterValues { it.size == 1 }.mapValues { it.value.first() }
        }
    }

    /**
     * Ways for all that [plan] misses beside those of its links that are [left], where the first new link gets the [number]. Null where
     * something finds no way, or none that costs no more than [most] with all others.
     */
    fun laid(plan: NetPlan, left: List<Link>, number: Int, pressure: Pressure, most: Long = Long.MAX_VALUE): List<Link>? {
        val state = State(plan, left.toMutableList())
        val news = ArrayList<Link>()
        var rest = most
        for ((i, missing) in plan.missing.withIndex()) {
            if (missing.isShut || state.groups.of(missing.from) == state.groups.of(missing.to)) continue
            if (rest < 0) return null
            val link = route(state, missing, number + i, pressure, minOf(rest, Int.MAX_VALUE.toLong()).toInt()) ?: return null
            if (most < Long.MAX_VALUE) rest -= priceOf(plan, listOf(link))
            news += link.also(state::add)
        }
        return news
    }

    /**
     * What the vias and tracks of the [links] of [plan] cost, where no others are in their way. A via that somebody put there and that is of
     * no use costs as much as another one, and tracks narrower than they are to be cost more.
     */
    fun costOf(plan: NetPlan, links: List<Link>): Long {
        val size = ground.lattice.size
        val idle = State(plan, links.toMutableList()).halfUsed(size).size * costs.via.toLong()
        return idle + priceOf(plan, links)
    }

    /** The same without what vias that are of no use cost. */
    fun priceOf(plan: NetPlan, links: List<Link>): Long {
        val size = ground.lattice.size
        if (costs.alone > 0) company.leaveOut(plan.links)
        val vias = links.flatMap(::viasOf).distinct().sumOf { costs.via + ground.history.last()[it].toLong() }
        return vias + links.sumOf { link ->
            val length = (1 until link.places.size).sumOf { i ->
                val place = link.places[i]
                val layer = place / size
                val isVia = layer != link.places[i - 1] / size
                if (isVia) {
                    0L
                } else {
                    costs.along(layer, place - link.places[i - 1], ground.lattice.width) +
                        ground.history[layer][place % size].toLong() + aloneAt(layer, place % size, place - link.places[i - 1])
                }
            }
            turnsOf(link) + if (link.sizes === plan.sizes) length else length + length / NARROW_SHARE
        }
    }

    /** What it costs that a step by [by] to the place [at] has no other track beside it. */
    private fun aloneAt(layer: Int, at: Int, by: Int): Int {
        val isAlone = costs.alone > 0 && !company.isAt(layer, at, Company.axisOf(by, ground.lattice.width))
        return if (isAlone) costs.alone else 0
    }

    private fun turnsOf(link: Link): Long {
        val places = link.places
        val size = ground.lattice.size
        return (2 until places.size).sumOf { i ->
            val isOnOne = places[i] / size == places[i - 1] / size && places[i - 1] / size == places[i - 2] / size
            if (isOnOne) costs.turn(places[i - 1] - places[i - 2], places[i] - places[i - 1], ground.lattice.width).toLong() else 0L
        }
    }

    /** What a net has already that is near [window]: its [links] and its [vias]. */
    fun workIn(window: Window, links: List<Link>, vias: List<Int>) = OwnWork(vias, links.filter { it.bounds.meets(window, gap) })

    /** The [places] of a way, for each layer. */
    fun placesOf(places: IntArray): List<Runs> {
        val all = List(ground.lattice.layers) { Runs() }
        for (place in places) {
            val at = place % ground.lattice.size
            val x = at % ground.lattice.width
            all[place / ground.lattice.size].add(at / ground.lattice.width, x, x)
        }
        return all
    }

    /** Finds a way for what is [missing], which gets the [number] and may cost no more than [most]. */
    fun route(state: State, missing: Missing, number: Int, pressure: Pressure, most: Int = Int.MAX_VALUE): Link? {
        val plan = state.plan
        val groups = state.groups
        val window = missing.box.inflated(missing.margin, whole)
        // From the smaller side, as all places of a side are looked at.
        val half = state.halfUsed(ground.lattice.size)
        val ends = listOf(missing.from, missing.to).map(groups::of).sortedWith(
            compareBy({ group -> half.keys.none { groups.of(it) == group } }, { countOf(state, it) }),
        )
        val best = otherSides(plan, half.filterKeys { groups.of(it) == ends[0] })
        val work = workIn(window, plan.links, state.links.filter { it.bounds.meets(window, gap) }.flatMap { viasOf(it) })
        val isNarrowFirst = missing.clashes >= WIDE_TRIES && pressure.look == Pressure.Look.FIRST
        var sizes: SizeClass? = plan.sizes.narrow?.takeIf { isNarrowFirst } ?: plan.sizes
        var isAtEdge = false
        var isCutShort = false
        while (sizes != null) {
            val isNarrow = sizes !== plan.sizes
            val places = placesOf(state, ends[0], isNarrow) to placesOf(state, ends[1], isNarrow)
            val way = search.find(Errand(plan.number, sizes, window, places, work, pressure.shared(plan.share), best, most))
            if (way != null) {
                val from = pieceAt(state, ends[0], way.first(), isNarrow)
                val to = pieceAt(state, ends[1], way.last(), isNarrow)
                val leads = plan.parts.getOrNull(from)?.leads?.get(way.first()) to plan.parts.getOrNull(to)?.leads?.get(way.last())
                return Link(number, sizes, way, Ends(from, to, leads), missing, ground.lattice).also {
                    it.stamp = stamps.of(way, sizes, leads)
                    if (costs.alone > 0) it.company = stamps.companyOf(it)
                }
            }
            isAtEdge = isAtEdge || search.isAtEdge
            isCutShort = isCutShort || search.isCutShort
            sizes = sizes.narrow
        }
        // That there is none for so little says nothing about others.
        if (isCutShort) return null
        val isWhole = !isAtEdge || (window.width == whole.width && window.height == whole.height)
        if (isWhole) missing.isShut = !pressure.isHard else missing.margin *= 2
        return null
    }

    /** The places of the vias [half] of [plan] on other layers than those that their tracks are on. */
    private fun otherSides(plan: NetPlan, half: Map<Int, Int>): List<Runs>? {
        if (half.isEmpty()) return null
        val all = List(ground.lattice.layers) { Runs() }
        for ((number, used) in half) {
            plan.parts[number].places.forEachIndexed { layer, runs ->
                if (layer != used) runs.forEach { y, from, to -> all[layer].add(y, from, to) }
            }
        }
        return all
    }

    private fun countOf(state: State, group: Int): Int =
        state.plan.parts.indices.sumOf { if (state.groups.of(it) == group) state.plan.parts[it].count else 0 } +
            state.linksOf(group).sumOf { it.places.size }

    private fun placesOf(state: State, group: Int, isNarrow: Boolean): List<Runs> {
        val parts = state.plan.parts.filterIndexed { i, _ -> state.groups.of(i) == group }
        val links = state.linksOf(group)
        if (parts.size == 1 && links.isEmpty()) return parts[0].placesFor(isNarrow)
        val all = List(ground.lattice.layers) { Runs() }
        for (part in parts) {
            part.placesFor(isNarrow).forEachIndexed { layer, runs ->
                runs.forEach { y, from, to -> all[layer].add(y, from, to) }
            }
        }
        for (link in links) {
            for (place in link.places) {
                val at = place % ground.lattice.size
                val x = at % ground.lattice.width
                all[place / ground.lattice.size].add(at / ground.lattice.width, x, x)
            }
        }
        return all
    }

    /** The piece of [group] that the place is on: a link where there is one, or else a part. */
    private fun pieceAt(state: State, group: Int, place: Int, isNarrow: Boolean): Int {
        val layer = place / ground.lattice.size
        val at = place % ground.lattice.size
        val x = at % ground.lattice.width
        val y = at / ground.lattice.width
        state.plan.parts.forEachIndexed { i, part ->
            if (state.groups.of(i) != group) return@forEachIndexed
            part.placesFor(isNarrow)[layer].forEach { row, from, to -> if (row == y && x in from..to) return i }
        }
        val link = state.linksOf(group).first { place in it.places }
        return state.plan.parts.size + link.number
    }

    /** Where the vias of [link] are. */
    fun viasOf(link: Link): List<Int> = (1 until link.places.size)
        .filter { link.places[it] / ground.lattice.size != link.places[it - 1] / ground.lattice.size }
        .map { link.places[it] % ground.lattice.size }

    private companion object {
        /** After so many clashes a net makes do with narrow tracks. */
        const val WIDE_TRIES = 4

        /** Narrow tracks cost more by one part in so many. */
        const val NARROW_SHARE = 4
    }
}
