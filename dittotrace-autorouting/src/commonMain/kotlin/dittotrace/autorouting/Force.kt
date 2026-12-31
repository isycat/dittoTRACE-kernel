package dittotrace.autorouting

import dittotrace.model.Uuid
import dittotrace.routing.Hole
import dittotrace.routing.RoutedItem

/** Says what a new way may push out where there is no other for it: what was laid here before. */
internal class Force(private val scope: Scope, private val dear: Map<Uuid, Int> = emptyMap()) {
    private val times = HashMap<Uuid, Int>()

    /** The track or via that [item] is, or is the hole of, if it may be pushed out. */
    fun yielding(item: RoutedItem): RoutedItem? {
        val whole = (item as? Hole)?.owner ?: item
        return whole.takeIf { it.parent?.let { scope.isOurs(it) } == true }
    }

    /** What it costs more to push [item] out, as it had to go somewhere else before. Else two could push each other out for ever. */
    fun extra(item: RoutedItem): Int =
        item.parent?.let { (times[it.item.id] ?: 0) * GRUDGE + (dear[it.item.id] ?: 0) + if (it.item.id in scope.favoured) FAVOUR else 0 }
            ?: 0

    /** Notes that the item with this [id] was laid by pushing others out. */
    fun note(id: Uuid) {
        times[id] = (times[id] ?: 0) + 1
    }

    companion object {
        /** What it costs to push something out, at each place where it is in the way. */
        const val PRICE = 60
        private const val GRUDGE = 120
        private const val FAVOUR = 300
    }
}
