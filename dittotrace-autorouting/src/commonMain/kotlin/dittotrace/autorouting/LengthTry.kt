package dittotrace.autorouting

import dittotrace.board.ItemKey
import dittotrace.board.checks.LimitedRoute
import dittotrace.board.checks.limitedRoutes
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PlacedItem
import dittotrace.model.Uuid

/** What is to get longer: tracks with these [keys], of [net], by [least] to [most], in nanometres or attoseconds. */
internal class LengthWish(val net: Int, val keys: Set<ItemKey>, val least: Double, val most: Double, val isTime: Boolean) {
    /** By how much, best. It is not right at a limit, as measuring is not all that exact. */
    val best: Double get() = if (most == Double.MAX_VALUE) least + SPARE_LENGTH else (least + most) / 2
}

/** What tracks get longer than they have to be. */
internal const val SPARE_LENGTH = 100_000.0

/** A board with the [routes] of [nets], which are to be of some length. */
internal class LengthTry(
    val book: RuleBook,
    val nets: List<Int>,
    private val routes: List<LimitedRoute>,
    private val withLengths: Set<Int>,
) {
    /** How many pieces of each net are still to be joined. The length of what is not joined is not known. */
    val open: Map<Int, Int> = book.facts.connectivity.value.let { all ->
        nets.associateWith { all.wiring(it).gaps.size }.filterValues { it > 0 }
    }
    val off: List<LimitedRoute> = routes.filter { it.isTooShort || it.isTooLong }

    /** The fewer the better. */
    val score: Int = off.size + open.values.sum()

    /** The tracks and vias that are as long as they are to be. */
    val kept: Set<Uuid> = (routes - off.toSet()).filter { it.net !in open }.flatMapTo(HashSet()) { route -> route.items.map { it.item.id } }

    /** The nets that are not right. */
    val bad: List<Int> = (off.map { it.net } + open.keys).distinct()

    /** What it costs to push each piece of the nets out, as [price] says of the net. */
    fun pricesOf(price: (Int) -> Int): Map<Uuid, Int> = buildMap {
        for ((net, all) in routes.groupBy { it.net }) {
            val own = price(net)
            for (route in all) for (item in route.items) put(item.item.id, own)
        }
    }

    /** What there is of [net] but for what is as it is to be. */
    fun looseOf(net: Int): List<PlacedItem> = buildList {
        book.facts.view.forEach { if (it.net == net && it.item.id !in kept) add(it) }
    }

    /** The less the better. What is pushed out can often be laid elsewhere. */
    fun cost(scope: Scope): Int = score * WORTH + book.facts.connectivity.value.let { all -> scope.nets.sumOf { all.wiring(it).gaps.size } }

    fun later(book: RuleBook): LengthTry = of(book, nets, withLengths)

    /** What there is to do where nothing is missing but length, the most first. */
    fun wishes(): List<LengthWish> {
        val short = off.filter { it.net !in open && it.isTooShort }
        val wishes = short.groupBy { route -> route.net to route.items.mapTo(HashSet()) { it.key } }.map { (key, all) ->
            val least = all.maxOf { it.least - it.amount }
            LengthWish(key.first, key.second, least, all.minOf { it.most - it.amount }, all.any { it.isTime })
        }
        return wishes.filter { it.least > 0 && it.most >= it.least }.sortedByDescending { it.least }
    }

    companion object {
        /** How many lines that are pushed out are worth one length that is right. */
        private const val WORTH = 4

        /** The state of [nets] among all those [withLengths]. */
        fun of(book: RuleBook, nets: List<Int>, withLengths: Set<Int>): LengthTry {
            val all = nets.toSet()
            return LengthTry(book, nets, book.limitedRoutes(withLengths).filter { it.net in all }, withLengths)
        }
    }
}
