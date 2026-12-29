package dittotrace.bench

import dittotrace.board.ItemKey
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.Box
import dittotrace.geometry.Contact
import dittotrace.geometry.Point
import dittotrace.geometry.distanceTo
import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** How many millimetres of the tracks of a board, and how many of its vias, are how near to the edge, to pads and to other tracks. */
internal class Nearness(private val book: RuleBook) {
    private val view get() = book.facts.view

    private val contact = Contact()

    /** How much is nearer than each of [STEPS] to one kind of thing. */
    private class Count(val name: String) {
        val tracks = DoubleArray(STEPS.size)
        val vias = IntArray(STEPS.size)
        var least = Int.MAX_VALUE

        fun add(distance: Int, length: Double) {
            least = minOf(least, distance)
            STEPS.forEachIndexed { i, step ->
                if (distance < step) if (length > 0) tracks[i] += length else vias[i]++
            }
        }

        override fun toString() = "$name least ${least / NANOMETRES} mm; " + STEPS.indices.joinToString { i ->
            "<${STEPS[i] / NANOMETRES}: ${tracks[i].toInt()} mm, ${vias[i]} vias"
        }
    }

    fun lines(): List<String> {
        val edge = Count("edge")
        val pads = Count("pads")
        val tracks = Count("tracks")
        view.forEach { item ->
            val places = when (item) {
                is TrackItem -> placesOn(item)
                is ViaItem -> listOf(item.item.at to 0.0)
                else -> emptyList()
            }
            val half = (item as? TrackItem)?.item?.width?.div(2) ?: (item.box.width / 2).toInt()
            for ((at, length) in places) {
                fun nearest(layers: LayerSet, isMeant: (PlacedItem) -> Boolean) = nearest(item.key, at, layers, isMeant) - half
                val copper = item.layers and LayerSet.ALL_COPPER
                edge.add(nearest(LayerSet.of(Layer.EDGE_CUTS)) { it is DrawnItem }, length)
                pads.add(nearest(copper) { it is PadItem && it.net != item.net }, length)
                tracks.add(nearest(copper) { (it is TrackItem || it is ViaItem) && it.net != item.net }, length)
            }
        }
        return listOf(edge, pads, tracks).map { it.toString() }
    }

    private fun placesOn(track: TrackItem): List<Pair<Point, Double>> {
        val from = track.item.start
        val way = track.item.end - from
        val length = from.distanceTo(track.item.end)
        val count = (length / BIT).toInt() + 1
        return List(count) { i ->
            val share = (i + HALF) / count
            from + Point((way.x * share).toInt(), (way.y * share).toInt()) to length / count / NANOMETRES
        }
    }

    private fun nearest(key: ItemKey, at: Point, layers: LayerSet, isMeant: (PlacedItem) -> Boolean): Int {
        var least = FAR
        for (layer in layers) {
            view.forEach(layer, Box(at.x, at.y, at.x, at.y).inflated(FAR)) { other ->
                val isNear = other.key != key && isMeant(other) && other.shape(layer)?.collides(at, FAR, contact) == true
                if (isNear) least = minOf(least, contact.distance)
            }
        }
        return least
    }

    private companion object {
        const val NANOMETRES = 1e6
        const val HALF = 0.5
        const val BIT = 200_000
        const val FAR = 2_000_000
        val STEPS = listOf(250_000, 350_000, 500_000, 1_000_000)
    }
}
