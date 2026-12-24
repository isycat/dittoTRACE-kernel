package dittotrace.board.editing

import dittotrace.board.Footprint
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.mirrored
import kotlin.math.abs

/** How many pads one footprint has at other places than another, and how many more and fewer. */
data class PadChanges(val moved: Int, val added: Int, val removed: Int) {
    val isAny: Boolean get() = moved + added + removed > 0
}

/** So near to each other pads are taken to be at one place. */
private const val PAD_TOLERANCE = 1000

/** The places of the pads in the frame of a footprint on the side that [isOnBack] says. */
internal fun Footprint.padPlaces(isOnBack: Boolean): List<Pair<String, Point>> =
    pads.map { it.number to if (isOnBack == this.isOnBack) it.at else it.at.mirrored(Point.ZERO, Flip.TOP_BOTTOM) }

/** What happens to the pads of this footprint where [other] takes its place. */
fun Footprint.padChanges(other: Footprint): PadChanges {
    val wanted = other.padPlaces(isOnBack).groupByTo(HashMap(), { it.first }, { it.second })
    val own = padPlaces(isOnBack).groupBy({ it.first }, { it.second })
    var changes = PadChanges(0, 0, 0)
    for (number in own.keys + wanted.keys) {
        val left = wanted[number].orEmpty().toMutableList()
        val lost = own[number].orEmpty().count { at ->
            val match = left.indexOfFirst { abs(it.x - at.x) <= PAD_TOLERANCE && abs(it.y - at.y) <= PAD_TOLERANCE }
            if (match >= 0) left.removeAt(match)
            match < 0
        }
        val moved = minOf(lost, left.size)
        changes = PadChanges(changes.moved + moved, changes.added + left.size - moved, changes.removed + lost - moved)
    }
    return changes
}

/** How the pads of [other] are turned and moved in the frame of this footprint to be where its own are. Null where that can not be told. */
fun Footprint.alignment(other: Footprint): Alignment? {
    fun List<Pair<String, Point>>.unique() = groupBy({ it.first }, { it.second }).mapNotNull { (number, at) ->
        at.singleOrNull()?.let { number to it }
    }.toMap()
    val own = padPlaces(isOnBack).unique()
    val wanted = other.padPlaces(isOnBack).unique()
    val shared = own.keys.filter { it in wanted }
    return Alignment.of(shared.map(wanted::getValue), shared.map(own::getValue))
}
