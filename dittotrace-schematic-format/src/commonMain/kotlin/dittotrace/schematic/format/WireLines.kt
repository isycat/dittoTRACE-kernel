package dittotrace.schematic.format

import dittotrace.drawing.Color
import dittotrace.drawing.Stroke
import dittotrace.drawing.format.FileOrder
import dittotrace.drawing.format.GivenIds
import dittotrace.drawing.format.IdMixer
import dittotrace.drawing.format.ItemForm
import dittotrace.drawing.format.NOTES
import dittotrace.drawing.format.RunPiece
import dittotrace.drawing.format.lineItem
import dittotrace.drawing.format.lined
import dittotrace.drawing.format.notes
import dittotrace.drawing.format.pieces
import dittotrace.drawing.format.run
import dittotrace.drawing.format.runsOf
import dittotrace.model.Uuid
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Junction
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.SchematicItem
import dittotrace.yaml.LineReader
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.read
import dittotrace.yaml.write

internal const val WIRES = "wires"
internal const val BUSES = "buses"
internal const val JUNCTIONS = "junctions"
internal const val NO_CONNECTS = "no connects"
internal const val BUS_ENTRIES = "bus entries"

/** Writes what wires a sheet. The ids of what is [named] elsewhere are written with it. */
internal class WireWriter(private val items: List<SchematicItem>, private val named: Set<Uuid>) {
    fun write(writer: YamlWriter) {
        val lines = items.filterIsInstance<Line>()
        writer.section(WIRES) { runs(lines.filter { it.kind == Line.Kind.WIRE }) }
        writer.section(BUSES) { runs(lines.filter { it.kind == Line.Kind.BUS }) }
        writer.section(BUS_ENTRIES) { marks(compareBy<BusEntry>({ it.at }, { it.size })) { entry(it) } }
        writer.section(JUNCTIONS) { marks(compareBy<Junction> { it.at }) { junction(it) } }
        writer.section(NO_CONNECTS) { marks(compareBy<NoConnect> { it.at }) { mark(it, NoConnectForm) { this[NoConnectForm.at] = it.at } } }
    }

    private fun YamlWriter.runs(lines: List<Line>) {
        val byLook = lines.groupBy { it.stroke to it.isLocked }
        for (look in byLook.keys.sortedWith(compareBy({ it.first }, { it.second }))) {
            val (joined, single) = byLook.getValue(look).partition { it.properties.isEmpty() && it.id !in named }
            val values = LineValues(WireForm)
            WireForm.stroke.set(values, look.first)
            values.say(WireForm.isLocked, look.second)
            if (joined.isNotEmpty()) for (run in runsOf(joined.map(::pieceOf))) lineItem { write(values).run(run) }
            for (item in single.sortedWith(BY_ENDS)) {
                values[WireForm.id] = item.id.takeIf { it in named }
                val run = runsOf(listOf(pieceOf(item))).single()
                lineItem(item.properties.isNotEmpty(), { write(values).run(run) }) { notes(item.properties) }
            }
        }
    }

    private fun pieceOf(line: Line) = RunPiece(line.start, line.end)

    private inline fun <reified T : SchematicItem> YamlWriter.marks(order: Comparator<T>, crossinline write: YamlWriter.(T) -> Unit) {
        val sorted = FileOrder(order) { YamlWriter(PLACES).apply { write(it) }.toByteArray() }.sorted(items.filterIsInstance<T>())
        for (item in sorted) write(item)
    }

    private fun YamlWriter.mark(item: SchematicItem, form: ItemForm, set: LineValues.() -> Unit) {
        val values = valuesOf(item, form, named).apply(set)
        lineItem(item.properties.isNotEmpty(), { write(values) }) { notes(item.properties) }
    }

    private fun YamlWriter.junction(item: Junction) = mark(item, JunctionForm) {
        this[JunctionForm.at] = item.at
        say(JunctionForm.diameter, item.diameter, 0)
        say(JunctionForm.color, item.color, Color.UNSPECIFIED)
    }

    private fun YamlWriter.entry(item: BusEntry) = mark(item, BusEntryForm) {
        this[BusEntryForm.at] = item.at
        this[BusEntryForm.size] = item.size
        BusEntryForm.stroke.set(this, item.stroke)
        say(BusEntryForm.joinsBuses, item.joinsBuses)
    }

    private companion object {
        val BY_ENDS = compareBy<Line> { minOf(it.start, it.end) }.thenBy { maxOf(it.start, it.end) }.thenBy { it.id }
    }
}

/** Reads what wires the sheet [sheet], and gives each to [add]. */
internal class WireReader(private val sheet: Uuid, private val ids: GivenIds, private val add: (SchematicItem) -> Unit) {
    private fun id(kind: IdMixer.Kind, id: Uuid?, mix: IdMixer.() -> Unit) = ids.unique(id ?: IdMixer(kind).add(sheet).apply(mix).id())

    /** Reads one item of a list, of which [readLine] reads the line. */
    private inline fun item(node: YamlNode, readLine: (line: LineReader, notes: Map<String, String>) -> Unit) {
        var notes = emptyMap<String, String>()
        node.lined({ key, entry -> if (key == NOTES) notes = entry.notes() else entry.unknown(key) }) { readLine(it, notes) }
    }

    fun lines(node: YamlNode, kind: Line.Kind) {
        val values = LineValues(WireForm)
        node.items { entry ->
            item(entry) { line, notes ->
                line.read(values)
                val stroke = WireForm.stroke.get(values)
                val isLocked = WireForm.isLocked in values
                var given = values[WireForm.id]
                line.pieces { from, mid, to ->
                    if (mid != null) line.fail("A wire has no arcs")
                    val id = id(IdMixer.Kind.WIRE, given) { add(kind.ordinal).add(from).add(to) }
                    given = null
                    add(Line(id, kind, from, to, stroke, isLocked = isLocked, properties = notes))
                }
            }
        }
    }

    private inline fun marks(node: YamlNode, form: ItemForm, read: (values: LineValues, notes: Map<String, String>) -> SchematicItem) {
        val values = LineValues(form)
        val items = ArrayList<YamlNode>().also { all -> node.items { all += it } }
        for (entry in items) {
            item(entry) { line, notes ->
                line.read(values)
                line.finish()
                add(read(values, notes))
            }
        }
    }

    fun junctions(node: YamlNode) = marks(node, JunctionForm) { values, notes ->
        val at = checkNotNull(values[JunctionForm.at])
        Junction(
            id(IdMixer.Kind.MARK, values[JunctionForm.id]) { add(at) },
            at,
            values[JunctionForm.diameter] ?: 0,
            values[JunctionForm.color] ?: Color.UNSPECIFIED,
            JunctionForm.isLocked in values,
            notes,
        )
    }

    fun noConnects(node: YamlNode) = marks(node, NoConnectForm) { values, notes ->
        val at = checkNotNull(values[NoConnectForm.at])
        NoConnect(id(IdMixer.Kind.MARK, values[NoConnectForm.id]) { add(at).add(1) }, at, NoConnectForm.isLocked in values, notes)
    }

    fun busEntries(node: YamlNode) = marks(node, BusEntryForm) { values, notes ->
        val at = checkNotNull(values[BusEntryForm.at])
        val size = checkNotNull(values[BusEntryForm.size])
        val stroke: Stroke = BusEntryForm.stroke.get(values)
        BusEntry(
            id(IdMixer.Kind.MARK, values[BusEntryForm.id]) { add(at).add(size) },
            at,
            size,
            stroke,
            BusEntryForm.joinsBuses in values,
            BusEntryForm.isLocked in values,
            notes,
        )
    }
}
