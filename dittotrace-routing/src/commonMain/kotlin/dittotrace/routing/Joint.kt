package dittotrace.routing

import dittotrace.geometry.Point

/** A place where things of one net meet on some layers. A changed joint is a new one. */
class Joint(
    val at: Point,
    val net: Int,
    val layers: LayerRange,
    val links: List<RoutedItem> = emptyList(),
    /** Whether lines are not to be followed through here. */
    val isLocked: Boolean = false,
) {
    fun count(kinds: Int): Int = links.count { it.isOf(kinds) }

    val via: RoutedVia? get() = links.firstNotNullOfOrNull { it as? RoutedVia }

    private inline fun twoPieces(test: (LinkedItem, LinkedItem) -> Boolean): Boolean {
        val pieces = links.filter { it.isOf(Kinds.TRACK) }
        return pieces.size == 2 && test(pieces[0] as LinkedItem, pieces[1] as LinkedItem)
    }

    /** Whether two pieces of one width meet here and nothing else that is real does. */
    fun isCorner(allowsLocked: Boolean = false): Boolean {
        if (links.size < 2 || (links.size > 2 && !allowsLocked)) return false
        if (links.any { !it.isVirtual && !it.isOf(Kinds.TRACK) }) return false
        return twoPieces { a, b -> (allowsLocked || !(a.isLocked || b.isLocked)) && a.width == b.width }
    }

    /** Whether one via joins just two pieces here. */
    val isPassedThroughVia: Boolean get() {
        val real = links.filter { !it.isVirtual }
        return real.size == 3 && real.count { it is RoutedVia } == 1 && real.count { it.isOf(Kinds.TRACK) } == 2
    }

    val isStitchingVia: Boolean get() = links.size == 1 && links[0] is RoutedVia

    /** Whether a track ends here and nothing else is here. */
    val isLooseEnd: Boolean get() = links.size == 1 && links[0] is RoutedSegment

    val isWidthChange: Boolean get() = count(Kinds.SEGMENT) == 2 && links.none { it is RoutedVia && !it.isVirtual } &&
        links.filter { it.isOf(Kinds.TRACK) }.let { (it[0] as LinkedItem).width != (it[1] as LinkedItem).width }

    /** The one piece that goes on from [from] here, or null where it ends or branches. */
    fun next(from: LinkedItem, followsLocked: Boolean = false): LinkedItem? {
        var other: LinkedItem? = null
        for (item in links) {
            if (item === from) continue
            if (item.isOf(Kinds.TRACK)) {
                if (item.net != from.net || !item.layers.overlaps(from.layers)) continue
                if (other != null) return null
                if (!item.isLocked || followsLocked) other = item as LinkedItem
            } else if (item.isOf(Kinds.SOLID or Kinds.VIA)) {
                if (!(item.isVirtual && followsLocked)) return null
            }
        }
        return other
    }

    fun meets(other: Joint): Boolean = at == other.at && net == other.net && layers.overlaps(other.layers)

    internal fun with(item: RoutedItem) = if (links.any { it === item }) this else Joint(at, net, layers, links + item, isLocked)

    internal fun without(item: RoutedItem): Joint {
        val rest = links.filter { it !== item }
        return Joint(at, net, if (rest.isEmpty()) LayerRange.NONE else layers, rest, isLocked)
    }

    internal fun locked(isLocked: Boolean) = Joint(at, net, layers, links, isLocked)

    /** This and [other] as one. */
    internal fun merged(other: Joint) = Joint(at, net, layers.merged(other.layers), links + other.links, isLocked || other.isLocked)
}
