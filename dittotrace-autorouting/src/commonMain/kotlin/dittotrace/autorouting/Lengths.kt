package dittotrace.autorouting

import dittotrace.board.BoardLayers
import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Box
import dittotrace.geometry.intersection
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.copperStack
import dittotrace.routing.RoutingBench
import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import kotlin.random.Random

/** Gives tracks that are shorter than rules want them turns, where there is room or where others can go elsewhere. */
internal class Lengths(private val scope: Scope, private val stop: StopSign, private val random: Random) {
    /**
     * [book] with the tracks of [nets] as long as rules want them, as far as that goes. Others are taken out that are in the way. What is
     * right then stays as it is until this is asked again. Up to [steps] times one that is not right is laid some other way.
     */
    fun matched(book: RuleBook, nets: List<Int>, steps: Int): RuleBook {
        scope.kept = emptySet()
        val start = LengthTry.of(book, nets)
        var best = start.later(turned(start))
        var left = steps
        while (best.score > 0 && left-- > 0 && !stop.isUp()) {
            val net = best.bad.minBy { times[it] ?: 0 }
            times[net] = (times[net] ?: 0) + 1
            val now = best
            val laid = othersOf(now, net, left)
            val tries = mapInParallel(laid.size) { i -> laid[i].let { it.later(turned(it)) } }
            val next = tries.minBy { it.cost(scope) }
            if (next.cost(scope) <= best.cost(scope)) best = next
        }
        scope.kept = best.kept
        return best.book
    }

    /** Some states with [net] laid other ways than [before], others pushed out for that, and those laid anew beside it. */
    private fun othersOf(before: LengthTry, net: Int, number: Int): List<LengthTry> {
        val seeds = List(WAYS_AT_ONCE) { random.nextInt() }
        return mapInParallel(seeds.size) { i ->
            val random = Random(seeds[i])
            val way =
                Way(
                    number * seeds.size + i,
                    layersFor(before.book, number + i).takeIf {
                        i % 2 == 1
                    },
                    before.pricesOf { random.nextInt(GRUDGE) },
                    random,
                )
            val pushed = pushedFor(before, net, way)
            val task = scope.task(
                pushed.open.keys,
                area = areaOf(pushed),
                fineness = Repairs.FINENESS[way.number % Repairs.FINENESS.size],
                care =
                2 + i,
            )
            before.later(Pass(pushed.book, task, stop, random).run())
        }
    }

    /** Where something of the nets is open, with room around it. */
    private fun areaOf(now: LengthTry): Box {
        val connectivity = now.book.facts.connectivity.value
        val ends = now.open.keys.flatMap {
            connectivity.wiring(it).gaps
        }.flatMap { listOf(it.from.at, it.to.at) }.map { Box(it.x, it.y, it.x, it.y) }
        val area = if (ends.isEmpty()) Box.EMPTY else ends.reduce(Box::merged).inflated(ROOM)
        return scope.options.area?.let { if (area.isEmpty) it else area.intersection(it) } ?: area
    }

    /** How often nets were laid anew. */
    private val times = HashMap<Int, Int>()

    private class Way(val number: Int, val layers: LayerSet?, val dear: Map<Uuid, Int>, val random: Random)

    private fun usualLayers(book: RuleBook): List<Layer> =
        book.facts.board.layers.let { all -> all.enabled.copperStack().filter { all.use(it) != BoardLayers.Use.POWER } }

    /** The outer layers and one of the others, another one for each [number], or null where there are no others. */
    private fun layersFor(book: RuleBook, number: Int): LayerSet? {
        val usual = usualLayers(book)
        val inner = usual.drop(1).dropLast(1)
        return if (inner.isEmpty()) null else LayerSet.of(listOf(usual.first(), usual.last(), inner[number % inner.size]))
    }

    private fun pushedFor(before: LengthTry, net: Int, way: Way): LengthTry {
        val items = if (net in before.open) before.looseOf(net) else before.off.filter { it.net == net }.flatMap { it.items }
        val gaps = before.book.facts.connectivity.value.wiring(net).gaps.flatMap {
            listOf(it.from.at, it.to.at)
        }.map { Box(it.x, it.y, it.x, it.y) }
        val area = (items.map { it.box } + gaps).reduce(Box::merged).inflated(ROOM).let { all ->
            scope.options.area?.let(all::intersection)
                ?: all
        }
        val gone = items.filter { scope.isOurs(it) }.mapTo(HashSet()) { it.key.handle }
        val bare = before.book.after(before.book.facts.board.edited { gone.forEach(::remove) })
        val task = scope.task(listOf(net), area, Repairs.FINENESS[way.number % Repairs.FINENESS.size], care = 2 + way.number)
        val laid = Pass(bare, task.forcing(Force(scope, way.dear), way.layers), stop, way.random).run()
        return before.later(laid)
    }

    /** The book of [before] with turns in all tracks that are too short, as far as that goes. */
    private fun turned(before: LengthTry): RuleBook {
        val wishes = before.wishes()
        if (wishes.isEmpty()) return before.book
        val bench = RoutingBench(before.book)
        val desk = LengthDesk(scope, before, bench)
        for (wish in wishes) if (!desk.grant(wish, false)) desk.grant(wish, true)
        var book = before.book
        var left = ROUNDS
        while (left-- > 0 && desk.world.added.isNotEmpty()) {
            book = before.book.after(bench.boardWith(desk.world, random))
            // Very short pieces do not count where rules ask how far it is from one part to another, so what came of it is measured.
            val off = before.later(book).off.groupBy { it.net }
            if (wishes.count { desk.corrected(it, off[it.net].orEmpty()) } == 0) return book
        }
        return if (desk.world.added.isEmpty()) before.book else book
    }

    private companion object {
        /** How often what got longer is measured, and made anew where it is not right. */
        const val ROUNDS = 4

        /** How dear the tracks of these nets are at most to one of them that is laid anew. Each time it is another one that gives way. */
        const val GRUDGE = 200
        const val WAYS_AT_ONCE = 4

        /** How far around what is wrong things are laid anew, in nanometres. */
        const val ROOM = 5_000_000
    }
}
