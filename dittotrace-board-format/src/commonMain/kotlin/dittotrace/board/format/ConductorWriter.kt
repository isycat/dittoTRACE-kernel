package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.Conductor
import dittotrace.board.PadStack
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.model.Layer
import dittotrace.model.NATURAL_ORDER
import dittotrace.model.Uuid
import dittotrace.yaml.LayerWords
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.write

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

/** Writes the tracks and vias of a board, each under its net. The ids of those that something names, [named], are written with them. */
internal class ConductorWriter(private val board: Board, private val named: Set<Uuid>) {
    private val track = LineValues(TrackForm)
    private val via = LineValues(ViaForm)

    /** The vias in the order of the file. */
    val vias = ArrayList<Via>()

    fun write(writer: YamlWriter) = writer.section("tracks") {
        val byNet = HashMap<String, MutableList<Conductor>>()
        board.items.forEach { _, item -> if (item is Conductor) byNet.getOrPut(board.nets.name(item.net)) { ArrayList() } += item }
        for (net in byNet.keys.sortedWith(NATURAL_ORDER)) section(net) { conductors(byNet.getValue(net)) }
    }

    private fun YamlWriter.conductors(all: List<Conductor>) {
        val tracks = all.filterIsInstance<Track>().groupBy { TrackLook(it.layer, it.width, it.hasMaskOpening, it.maskMargin, it.isLocked) }
        for (look in tracks.keys.sorted()) {
            val (joined, single) = tracks.getValue(look).partition { it.properties.isEmpty() && it.id !in named }
            set(look)
            if (joined.isNotEmpty()) for (run in runsOf(joined)) lineItem { write(track).run(run) }
            for (item in single.sortedWith(BY_PLACE)) {
                track[TrackForm.id] = item.id.takeIf { it in named }
                val run = runsOf(listOf(item)).single()
                lineItem(item.properties.isNotEmpty(), { write(track).run(run) }) { notes(item.properties) }
            }
        }
        for (item in all.filterIsInstance<Via>().sortedWith(BY_HOLE)) {
            vias += item
            via.set(item, item.id.takeIf { it in named })
            val hasSizes = item.stack.mode != PadStack.Mode.SAME
            lineItem(hasSizes || item.properties.isNotEmpty(), { write(via) }) {
                if (hasSizes) sizes(item.stack)
                notes(item.properties)
            }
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

    private fun YamlWriter.sizes(stack: PadStack) = section(SIZES) {
        for (layer in stack.shapes.keys.sorted()) {
            if (layer == Layer.FRONT_COPPER) continue
            val isInner = stack.mode == PadStack.Mode.FRONT_INNER_BACK && layer == PadStack.INNER
            line(if (isInner) INNER_LAYERS else LayerWords.of(layer)) { length(stack.shapes.getValue(layer).size.x) }
        }
    }

    private companion object {
        val BY_PLACE = compareBy<Track> { minOf(it.start, it.end) }.thenBy { maxOf(it.start, it.end) }.thenBy { it.id }
        val BY_HOLE = compareBy<Via>({ it.at }, { it.first }, { it.last }, { it.stack.main.size.x }, { it.drill }, { it.id })
    }
}

private fun dittotrace.yaml.LineWriter.run(run: TrackRun) {
    for (i in run.points.indices) {
        point(run.points[i])
        run.mids[i]?.let { point(it, "~") }
    }
}
