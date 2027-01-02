package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.Conductor
import dittotrace.board.PadStack
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.Via
import dittotrace.drawing.format.LINE
import dittotrace.drawing.format.RunPiece
import dittotrace.drawing.format.lineItem
import dittotrace.drawing.format.notes
import dittotrace.drawing.format.run
import dittotrace.drawing.format.runsOf
import dittotrace.model.Layer
import dittotrace.model.NATURAL_ORDER
import dittotrace.model.Uuid
import dittotrace.yaml.LayerWords
import dittotrace.yaml.LineValues
import dittotrace.yaml.LineWriter
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.write

private fun pieceOf(track: Track) = RunPiece(track.start, track.end, (track as? TrackArc)?.mid)

/** The key for the size of a via on all inner layers. */
internal const val INNER_LAYERS = "inner"
internal const val SIZES = "sizes"

/** What tracks must have in common to be joined. */
private data class TrackLook(val layer: Layer, val width: Int, val hasMaskOpening: Boolean, val maskMargin: Int?, val isLocked: Boolean) :
    Comparable<TrackLook> {
    override fun compareTo(other: TrackLook): Int = compareValuesBy(
        this,
        other,
        { it.layer },
        { it.width },
        { it.hasMaskOpening },
        { it.maskMargin },
        { it.isLocked },
    )
}

/**
 * Writes the tracks and vias of a board, each under its net. The ids of those that something names, [named], are written with them, and
 * that of any other via where it is not the one that it would get from its place, so that vias keep their ids.
 */
internal class ConductorWriter(private val board: Board, private val named: Set<Uuid>) {
    private val track = LineValues(TrackForm)
    private val via = LineValues(ViaForm)

    /** The vias in the order of the file. */
    val vias = ArrayList<Via>()

    fun write(writer: YamlWriter) = writer.section("tracks") {
        val byNet = HashMap<String, MutableList<Conductor>>()
        board.items.forEach { _, item -> if (item is Conductor) byNet.getOrPut(board.nets.name(item.net)) { ArrayList() } += item }
        for (net in byNet.keys.sortedWith(NATURAL_ORDER)) section(net) { conductors(byNet.getValue(net), netIdOf(net)) }
    }

    private fun YamlWriter.conductors(all: List<Conductor>, netId: Long) {
        val tracks = all.filterIsInstance<Track>().groupBy { TrackLook(it.layer, it.width, it.hasMaskOpening, it.maskMargin, it.isLocked) }
        for (look in tracks.keys.sorted()) {
            val (joined, single) = tracks.getValue(look).partition { it.properties.isEmpty() && it.id !in named }
            set(look)
            if (joined.isNotEmpty()) for (run in runsOf(joined.map(::pieceOf))) lineItem { write(track).run(run) }
            for (item in single.sortedWith(BY_PLACE)) {
                track[TrackForm.id] = item.id.takeIf { it in named }
                val run = runsOf(listOf(pieceOf(item))).single()
                lineItem(item.properties.isNotEmpty(), { write(track).run(run) }) { notes(item.properties) }
            }
        }
        for (item in all.filterIsInstance<Via>().sortedWith(BY_HOLE)) {
            vias += item
            via.set(item, item.id.takeIf { it in named || it != viaIdOf(netId, item.at, item.first, item.last) })
            lineItem(item.hasMore, { write(via) }) { more(item) }
        }
    }

    private fun set(look: TrackLook) {
        track.clear()
        track[TrackForm.layer] = look.layer
        track[TrackForm.width] = look.width
        track.say(TrackForm.hasMaskOpening, look.hasMaskOpening)
        track[TrackForm.maskMargin] = look.maskMargin
        track.say(TrackForm.isLocked, look.isLocked)
    }

    private companion object {
        val BY_PLACE = compareBy<Track> { minOf(it.start, it.end) }.thenBy { maxOf(it.start, it.end) }.thenBy { it.id }
        val BY_HOLE = compareBy<Via>({ it.at }, { it.first }, { it.last }, { it.stack.main.size.x }, { it.drill }, { it.id })
    }
}

/** Whether not all of the via fits in one line. */
private val Via.hasMore: Boolean get() = stack.mode != PadStack.Mode.SAME || properties.isNotEmpty()

private fun YamlWriter.more(via: Via) {
    val stack = via.stack
    if (stack.mode != PadStack.Mode.SAME) {
        section(SIZES) {
            for (layer in stack.shapes.keys.sorted()) {
                if (layer == Layer.FRONT_COPPER) continue
                val isInner = stack.mode == PadStack.Mode.FRONT_INNER_BACK && layer == PadStack.INNER
                line(if (isInner) INNER_LAYERS else LayerWords.of(layer)) { length(stack.shapes.getValue(layer).size.x) }
            }
        }
    }
    notes(via.properties)
}

/** Writes a [via] that is not on a board but the pattern for others, without its net. */
internal fun YamlWriter.via(key: String, via: Via) {
    val values = LineValues(ViaForm)
    values.set(via, null)
    if (!via.hasMore) return line(key) { write(values) }
    section(key) {
        line(LINE) { write(values) }
        more(via)
    }
}
