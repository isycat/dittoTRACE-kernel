package dittotrace.board.format

import dittotrace.board.Conductor
import dittotrace.board.Nets
import dittotrace.board.PadStack
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.drawing.format.NOTES
import dittotrace.drawing.format.lined
import dittotrace.drawing.format.notes
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.yaml.LayerWords
import dittotrace.yaml.LineReader
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlNode
import dittotrace.yaml.read

/** Reads the tracks and vias of a board, and gives each to [add]. */
internal class ConductorReader(private val nets: Nets.Editor, private val ids: GivenIds, private val add: (Conductor) -> Unit) {
    private val track = LineValues(TrackForm)
    private val via = LineValues(ViaForm)
    private val stacks = ViaStacks()
    private var net = Nets.NONE
    private var netId = 0L

    /** The vias in the order of the file. */
    val vias = ArrayList<Via>()

    /** The nets that are there more than once, as Git can leave them where it merges two branches. */
    val repeated = LinkedHashSet<String>()

    fun read(node: YamlNode) {
        val seen = HashSet<String>()
        node.entries(mayRepeat = true) { name, items ->
            if (!seen.add(name)) repeated += name
            net = if (name.isEmpty()) Nets.NONE else nets.named(name)
            netId = IdMixer(IdMixer.Kind.TRACK).add(name).id().low
            items.items(::readItem)
        }
    }

    /** Reads a via on the net called [netName] that is the pattern for others. */
    fun readTemplate(node: YamlNode, netName: String): Via {
        net = if (netName.isEmpty()) Nets.NONE else nets.named(netName)
        readItem(node)
        return vias.singleOrNull() ?: node.fail("There should be a via here")
    }

    private fun readItem(node: YamlNode) {
        var notes = emptyMap<String, String>()
        var sizes: YamlNode? = null
        node.lined({ key, entry ->
            when (key) {
                NOTES -> notes = entry.notes()
                SIZES -> sizes = entry
                else -> entry.unknown(key)
            }
        }) { line ->
            if (line.startsWith(ViaForm.start)) return readVia(line, notes, sizes)
            sizes?.fail("Only vias have sizes on other layers")
            readRun(line, notes)
        }
    }

    private fun readRun(line: LineReader, notes: Map<String, String>) {
        line.read(track)
        val look = Look(notes)
        var from = line.point()
        while (!line.isAtEnd) {
            val mid = if (line.skipMark('~')) line.point() else null
            val to = line.point()
            add(look.piece(from, mid, to))
            from = to
        }
        if (look.count == 0) line.fail("A track needs two places")
    }

    /** What the pieces of the line that was just read have in common. */
    private inner class Look(private val notes: Map<String, String>) {
        private val layer = checkNotNull(track[TrackForm.layer])
        private val width = checkNotNull(track[TrackForm.width])
        private val hasMaskOpening = TrackForm.hasMaskOpening in track
        private val maskMargin = track[TrackForm.maskMargin]
        private val isLocked = TrackForm.isLocked in track
        private val id = track[TrackForm.id]
        var count = 0
            private set

        private fun id(from: Point, mid: Point?, to: Point): Uuid {
            if (id != null && count++ == 0) return ids.unique(id)
            count++
            val mixer = IdMixer(IdMixer.Kind.TRACK).add(netId).add(layer.id).add(from).add(to)
            return ids.unique((if (mid == null) mixer else mixer.add(mid)).id())
        }

        fun piece(from: Point, mid: Point?, to: Point): Track {
            val id = id(from, mid, to)
            return if (mid == null) {
                TrackSegment(id, from, to, width, layer, net, hasMaskOpening, maskMargin, isLocked, notes)
            } else {
                TrackArc(id, from, mid, to, width, layer, net, hasMaskOpening, maskMargin, isLocked, notes)
            }
        }
    }

    private fun readVia(line: LineReader, notes: Map<String, String>, sizes: YamlNode?) {
        line.read(via)
        line.finish()
        val kinds = ViaForm.kind.filterValues { it in via }
        if (kinds.size > 1) line.fail("A via is of one kind")
        val kind = kinds.keys.firstOrNull() ?: Via.Kind.THROUGH
        val (first, last) = kinds.values.firstOrNull()?.let { via[it] } ?: (Layer.FRONT_COPPER to Layer.BACK_COPPER)
        val at = checkNotNull(via[ViaForm.at])
        val (mode, own) = sizes?.let(::readSizes) ?: (PadStack.Mode.SAME to emptyMap())
        val id = via[ViaForm.id] ?: IdMixer(IdMixer.Kind.VIA).add(netId).add(at).add(first.id).add(last.id).id()
        val item = Via(
            ids.unique(id),
            at,
            stacks.of(via, first, last, own, mode),
            kind,
            first,
            last,
            net,
            ViaForm.isFree in via,
            teardrops = ViaForm.teardrops.get(via),
            isLocked = ViaForm.isLocked in via,
            properties = notes,
        )
        vias += item
        add(item)
    }

    private fun readSizes(node: YamlNode): Pair<PadStack.Mode, Map<Layer, Int>> {
        var mode = PadStack.Mode.PER_LAYER
        val sizes = LinkedHashMap<Layer, Int>()
        node.entries { key, entry ->
            val size = entry.line().length()
            if (key == INNER_LAYERS) mode = PadStack.Mode.FRONT_INNER_BACK
            val layer = if (key == INNER_LAYERS) PadStack.INNER else LayerWords.find(key)?.takeIf { it.isCopper } ?: entry.unknown(key)
            sizes[layer] = size
        }
        return mode to sizes
    }
}
