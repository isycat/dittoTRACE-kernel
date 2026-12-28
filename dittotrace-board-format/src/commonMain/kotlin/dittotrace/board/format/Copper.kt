package dittotrace.board.format

import dittotrace.board.BoardDrawing
import dittotrace.board.DrawnText
import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneFill
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.arcIndex
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.packing.murmurHash128

/** The items of a board that copper is worked out for, in the order of its file. */
internal class CopperItems(val parts: List<Footprint>, val vias: List<Via>, val areas: List<Zone>, val drawings: List<BoardDrawing>)

/**
 * What is worked out from a board and takes long to work out again: the fills of its areas, the rings that they need, and the areas of
 * the teardrops, which are kept as a text of the same form as the areas of the board, and the outlines of texts in fonts. It is only good for the files that its sum is of.
 */
internal class CopperWriter(private val copperLayers: Int) {
    private val packer = NumberPacker()

    fun write(sum: Uuid, items: CopperItems, teardrops: ByteArray, teardropAreas: List<Zone>): ByteArray {
        packer.number(VERSION)
        packer.signed(sum.high)
        packer.signed(sum.low)
        packer.bytes(teardrops)
        for (area in teardropAreas) fills(area)
        for (area in items.areas) fills(area)
        for (via in items.vias) rings(via.zoneLayers)
        for (part in items.parts) part(part)
        drawnTexts { change -> items.drawings.forEach { it.withDrawnTexts(change) } }
        return packer.toByteArray()
    }

    private fun part(part: Footprint) {
        val seen = part.fromFront(copperLayers)
        // What is on the back has the order that it has from the front.
        for (i in BoardOrder.zones.indices(seen.zones)) fills(part.zones[i])
        val padCount = part.pads.count { it.zoneLayers != null }
        packer.number(padCount)
        if (padCount > 0) {
            BoardOrder.pads.indices(seen.pads).map { part.pads[it] }.forEachIndexed { i, pad ->
                if (pad.zoneLayers == null) return@forEachIndexed
                packer.number(i)
                rings(pad.zoneLayers)
            }
        }
        var hasDrawnTexts = false
        part.withDrawnTexts { text -> text.also { if (it != null) hasDrawnTexts = true } }
        if (!hasDrawnTexts) return packer.number(0)
        val inOrder = part.copy(drawings = BoardOrder.drawings.indices(seen.drawingsAsSeen()).map { part.drawings[it] })
        drawnTexts { inOrder.withDrawnTexts(it) }
    }

    /** The number of texts that outlines are kept of, and those with their places among all texts that [visit] goes through. */
    private fun drawnTexts(visit: ((DrawnText?) -> DrawnText?) -> Unit) {
        val drawn = ArrayList<DrawnText?>()
        visit { text -> text.also { drawn += it } }
        packer.number(drawn.count { it != null })
        drawn.forEachIndexed { i, text ->
            if (text == null) return@forEachIndexed
            packer.number(i)
            packer.text(text.text)
            packer.signed(text.angle.degrees.toRawBits())
            packer.number(text.polygons.size)
            for (line in text.polygons) line(line)
        }
    }

    /** Nothing, or one more than a number with a bit for each copper layer. */
    private fun rings(layers: LayerSet?) =
        packer.number(if (layers == null) 0 else layers.copper.fold(1L) { bits, layer -> bits + (1L shl layer.copperOrdinal) })

    private fun fills(area: Zone) {
        packer.number(if (area.isFilled) 1 else 0)
        packer.number(area.fills.size)
        for (layer in area.fills.keys.sorted()) {
            val fill = area.fills.getValue(layer)
            packer.number(layer.id)
            packer.number(fill.polygons.polygons.size)
            fill.polygons.polygons.forEachIndexed { i, polygon ->
                packer.number(if (i in fill.islands) 1 else 0)
                packer.number(polygon.contours.size)
                for (line in polygon.contours) line(line)
            }
        }
    }

    /** The corners, each as its way from the one before. Where there are arcs, each corner says whether it starts one. */
    private fun line(line: Polyline) {
        val hasArcs = line.arcs.isNotEmpty()
        packer.number(if (hasArcs) 1 else 0)
        var last = Point.ZERO
        fun corner(at: Point) {
            packer.signed((at.x - last.x).toLong())
            packer.signed((at.y - last.y).toLong())
            last = at
        }
        if (!hasArcs) {
            packer.number(line.size)
            for (i in line.indices) corner(line[i])
            return
        }
        val starts = line.indices.filter { it == 0 || line.arcIndex(it) < 0 || line.arcIndex(it) != line.arcIndex(it - 1) }
        packer.number(starts.size)
        for (i in starts) {
            val arc = line.arcs.getOrNull(line.arcIndex(i))
            packer.number(if (arc == null) 0 else 1)
            if (arc == null) corner(line[i]) else listOf(arc.start, arc.mid, arc.end).forEach(::corner)
        }
    }

    companion object {
        /** Grows whenever a file is written in another way or fills are worked out in another way: older files are then not used. */
        const val VERSION = 1
    }
}

/** Reads what a [CopperWriter] wrote. */
internal class CopperReader(bytes: ByteArray) {
    private val numbers = NumberUnpacker(bytes)
    private val isKnown = numbers.int() == CopperWriter.VERSION
    private val sum = if (isKnown) Uuid(numbers.signed(), numbers.signed()) else Uuid.NIL

    /** Whether this was worked out from the files with this [sum]. */
    fun isFor(sum: Uuid): Boolean = isKnown && this.sum == sum

    /** The [items] with their copper, and the teardrops that [readAreas] reads from their text. */
    fun read(items: CopperItems, readAreas: (ByteArray) -> List<Zone>): Pair<CopperItems, List<Zone>> {
        val teardrops = readAreas(numbers.bytes()).map(::filled)
        val areas = items.areas.map(::filled)
        val vias = items.vias.map { via -> rings()?.let { via.copy(zoneLayers = it) } ?: via }
        val parts = items.parts.map(::part)
        val nextText = drawnTexts()
        val drawings = if (nextText == null) items.drawings else items.drawings.map { it.withDrawnTexts(nextText) }
        return CopperItems(parts, vias, areas, drawings) to teardrops
    }

    private fun part(part: Footprint): Footprint = withCopper(part).let { filled -> drawnTexts()?.let(filled::withDrawnTexts) ?: filled }

    /** Reads outlines of texts. What this gives says those of one text after the other; null where there are none. */
    private fun drawnTexts(): ((DrawnText?) -> DrawnText?)? {
        val count = numbers.count()
        if (count == 0) return null
        val drawn = HashMap<Int, DrawnText>()
        repeat(count) {
            val i = numbers.int()
            val text = numbers.text()
            val angle = Angle(Double.fromBits(numbers.signed()))
            drawn[i] = DrawnText(text, angle, List(numbers.count()) { line() })
        }
        var at = 0
        return { drawn[at++] }
    }

    private fun withCopper(part: Footprint): Footprint {
        val zones = part.zones.map(::filled)
        val count = numbers.count()
        if (count == 0 && zones.isEmpty()) return part
        val pads = part.pads.toMutableList<Pad>()
        repeat(count) {
            val i = numbers.int()
            if (i !in pads.indices) throw PackedNumbersError()
            pads[i] = pads[i].copy(zoneLayers = rings())
        }
        return part.copy(pads = pads, zones = zones)
    }

    private fun rings(): LayerSet? {
        val bits = numbers.number()
        if (bits == 0L) return null
        var left = bits - 1
        var layers = LayerSet.NONE
        while (left != 0L) {
            layers += copperLayer(left.countTrailingZeroBits())
            left = left and left - 1
        }
        return layers
    }

    private fun filled(area: Zone): Zone {
        val isFilled = numbers.int() == 1
        val count = numbers.count()
        if (!isFilled && count == 0) return area
        val fills = LinkedHashMap<Layer, ZoneFill>(count)
        repeat(count) {
            val layer = Layer(numbers.int())
            val islands = HashSet<Int>()
            val polygons = ArrayList<Polygon>()
            repeat(numbers.count()) { i ->
                if (numbers.int() == 1) islands += i
                polygons += Polygon(MutableList(numbers.count()) { line() })
            }
            fills[layer] = ZoneFill(PolygonSet(polygons), islands)
        }
        return area.copy(isFilled = isFilled, fills = fills)
    }

    private fun line(): Polyline {
        val hasArcs = numbers.int() == 1
        val count = numbers.count()
        var at = Point.ZERO
        fun corner(): Point {
            at = Point(at.x + numbers.signed().toInt(), at.y + numbers.signed().toInt())
            return at
        }
        if (!hasArcs) return Polyline(PointList(LongArray(count) { corner().packed }, count), closed = true)
        val line = Polyline(closed = true)
        repeat(count) { if (numbers.int() == 0) line.add(corner()) else line.add(Arc(corner(), corner(), corner(), 0)) }
        return line
    }
}

private fun copperLayer(ordinal: Int): Layer = when (ordinal) {
    0 -> Layer.FRONT_COPPER
    Layer.MAX_COPPER - 1 -> Layer.BACK_COPPER
    else -> Layer.inner(ordinal)
}

/** The sum of all that the copper of a board follows from. Line ends are taken as a line feed, however Git gave them. */
internal fun sumOf(files: List<ByteArray>): Uuid = files.fold(Uuid.NIL) { sum, file ->
    val (high, low) = murmurHash128(file.withPlainLineEnds(), sum.hashCode())
    Uuid(high, low) xor Uuid(sum.low.rotateLeft(1), sum.high)
}

private fun ByteArray.withPlainLineEnds(): ByteArray {
    val carriageReturn = '\r'.code.toByte()
    if (carriageReturn !in this) return this
    var size = 0
    val plain = ByteArray(this.size)
    for (byte in this) if (byte != carriageReturn) plain[size++] = byte
    return plain.copyOf(size)
}
