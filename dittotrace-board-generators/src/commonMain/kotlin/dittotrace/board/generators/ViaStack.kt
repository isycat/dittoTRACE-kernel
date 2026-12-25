package dittotrace.board.generators

import dittotrace.board.Board
import dittotrace.board.Generator
import dittotrace.board.Generator.Flag
import dittotrace.board.Generator.Path
import dittotrace.board.Generator.Place
import dittotrace.board.Generator.Text
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.distanceTo
import dittotrace.geometry.resized
import dittotrace.geometry.toList
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.copperStack
import dittotrace.model.layersBetween

/**
 * Microvias that go from [first] to [last] together, each from one copper layer to the next. They are on top of each
 * other, or [isStaggered] side by side with a track from one to the next.
 */
data class ViaStack(
    val at: Point,
    val first: Layer = Layer.FRONT_COPPER,
    val last: Layer = Layer.IN_1,
    val isStaggered: Boolean = false,
    /** How far staggered vias are from each other where [places] does not say. */
    val pitch: Int = 0,
    /** The middles of staggered vias. Vias past the last one go on the way that the last two went. */
    val places: List<Point> = emptyList(),
    val isFilled: Boolean = true,
    /** Whether the vias that reach an outer layer are capped there. */
    val isCapped: Boolean = false,
    /** The size of the vias, or null for the usual one of the board. */
    val diameter: Int? = null,
    val drill: Int? = null,
    /** Whether the net class says how large the vias are, and not [diameter] and [drill]. */
    val hasClassSize: Boolean = false,
    /** The name of the settings that the stack was made from. */
    val preset: String = "",
) {
    /** The copper layers of the stack, from the first to the last. There are none where [board] does not have both. */
    fun layers(board: Board): List<Layer> {
        val copper = board.layers.enabled and LayerSet.ALL_COPPER
        return if (first == last || first !in copper || last !in copper) emptyList() else layersBetween(first, last, copper.size)
    }

    /** The middle of the via with this [number], from 0. */
    fun place(number: Int): Point {
        if (!isStaggered) return at
        places.getOrNull(number)?.let { return it }
        if (places.size < 2) return at + Point(pitch, 0) * number
        val step = (places[places.lastIndex] - places[places.lastIndex - 1]).resized(pitch)
        val isStuck = step == Point.ZERO
        return if (isStuck) at + Point(pitch, 0) * number else places.last() + step * (number - places.lastIndex)
    }

    /** Those of [tracks] that join vias of the stack in [board], and so belong to it. */
    fun links(tracks: List<TrackSegment>, net: Int, board: Board): List<TrackSegment> {
        val layers = layers(board).drop(1).dropLast(1)
        val places = if (isStaggered) places.toSet() else setOf(at)
        return tracks.filter { it.net == net && it.layer in layers && it.start != it.end && it.start in places && it.end in places }
    }

    /** The stack with [pitch] from each via to the next, in the direction they have. */
    fun withPitch(pitch: Int): ViaStack = copy(
        pitch = pitch,
        places = if (places.size < 2) {
            places
        } else {
            places.zipWithNext { a, b -> (b - a).resized(pitch) }.runningFold(places.first(), Point::plus)
        },
    )

    /** What [old], or a new generator with its values, is with the values of this stack. */
    fun addTo(old: Generator): Generator = old.copy(
        type = TYPE,
        layer = first,
        values = old.values - "hops" + buildMap {
            put("origin", Place(at))
            put(Generator.FIRST_LAYER, Text(first.fileName))
            put(Generator.LAST_LAYER, Text(last.fileName))
            put("style", Text(if (isStaggered) STAGGERED else "stacked"))
            put("filled", Flag(isFilled))
            put("capped", Flag(isCapped))
            put("use_netclass", Flag(hasClassSize))
            put("preset", Text(preset))
            put("pitch", pitch.asNumber())
            put("via_size", (diameter ?: 0).asNumber())
            put("via_drill", (drill ?: 0).asNumber())
            if (places.isNotEmpty()) put("hops", Path(Polyline().also { line -> places.forEach { line.add(it, allowDuplicate = true) } }))
        },
    )

    companion object {
        const val TYPE: String = Generator.VIA_STACK
        const val NAME: String = "Microvia Stack"
        private const val STAGGERED = "staggered"

        /** The stack that [generator] makes, or null where it makes something else. */
        fun of(generator: Generator): ViaStack? = if (generator.type != TYPE) {
            null
        } else {
            with(generator) {
                ViaStack(
                    at = place("origin") ?: Point.ZERO,
                    first = copper(Generator.FIRST_LAYER) ?: layer,
                    last = copper(Generator.LAST_LAYER) ?: Layer.IN_1,
                    isStaggered = text("style") == STAGGERED,
                    pitch = length("pitch") ?: 0,
                    places = path("hops")?.points?.toList().orEmpty(),
                    isFilled = flag("filled") ?: true,
                    isCapped = flag("capped") ?: false,
                    diameter = length("via_size")?.takeIf { it > 0 },
                    drill = length("via_drill")?.takeIf { it > 0 },
                    hasClassSize = flag("use_netclass") ?: false,
                    preset = text("preset").orEmpty(),
                )
            }
        }

        private fun Generator.copper(name: String): Layer? = text(name)?.let(Layer::ofFileName)?.takeIf { it.isCopper }

        /** The layer at the other end of a stack from [first] to [last] that is begun on [from], or null where it has no end there. */
        fun otherEnd(first: Layer, last: Layer, from: Layer): Layer? = when {
            first == last -> null
            from == first -> last
            from == last -> first
            else -> null
        }

        /** The stack that [vias] of [board] make up, or why they do not. */
        fun of(vias: List<Via>, board: Board): Found {
            val made = board.all<Generator>().flatMapTo(HashSet()) { it.members }
            val isStack = vias.size >= 2 && vias.none { it.kind != Via.Kind.MICRO || it.id in made || it.net != vias.first().net }
            if (!isStack) return Found.NoStack
            if (vias.any { it.diameter != vias.first().diameter || it.drill != vias.first().drill }) return Found.SizesDiffer
            val order = (board.layers.enabled and LayerSet.ALL_COPPER).copperStack()
            val sorted = vias.sortedBy { order.indexOf(it.first) }
            val top = order.indexOf(sorted.first().first)
            val isInOrder = top >= 0 && sorted.withIndex().all { (i, via) ->
                via.first == order.getOrNull(top + i) && via.last == order.getOrNull(top + i + 1)
            }
            return if (isInOrder) Found.Stack(stackOf(sorted, order[top], order[top + sorted.size], board)) else Found.NoStack
        }

        private fun stackOf(sorted: List<Via>, first: Layer, last: Layer, board: Board): ViaStack {
            val isStaggered = sorted.any { it.at != sorted.first().at }
            val places = if (isStaggered) sorted.map { it.at } else emptyList()
            return ViaStack(
                at = sorted.first().at,
                first = first,
                last = last,
                isStaggered = isStaggered,
                pitch = if (isStaggered) places[0].distanceTo(places[1]).toInt() else 0,
                places = places,
                isFilled = !isStaggered || (sorted.first().stack.isFilled ?: board.setup.vias.isFilled),
                isCapped = sorted.any { (it.first.isOuterCopper || it.last.isOuterCopper) && it.stack.isCapped == true },
                diameter = sorted.first().diameter,
                drill = sorted.first().drill,
            )
        }

        private val Via.diameter: Int get() = width(first)
    }

    sealed interface Found {
        data class Stack(val stack: ViaStack) : Found

        data object NoStack : Found

        /** All vias of a stack have one size. */
        data object SizesDiffer : Found
    }
}
