package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.TakenPart
import dittotrace.model.LibraryId
import dittotrace.model.NATURAL_ORDER
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag

internal const val WAS = "was"
internal const val REMOVED_HERE = "removed here"
internal const val NEVER_MATCHED = "never matched"

/** What a [board] has changed itself since it last matched its schematic, as its file says it. */
internal class OwnChanges(board: Board) {
    /** What the parts were before, by the ids of their footprints. */
    val parts: Map<Uuid, Pair<TakenPart, TakenPart>> = HashMap<Uuid, Pair<TakenPart, TakenPart>>().also { map ->
        board.items.forEach { _, item ->
            if (item is Footprint) board.taken.of(item, board)?.let { map[item.id] = it to TakenPart.of(item, board.nets) }
        }
    }
    private val removed = board.taken.removedFrom(board).entries.sortedWith(
        compareBy(NATURAL_ORDER) { part: Map.Entry<UuidPath, String> -> part.value }.thenBy { it.key },
    )
    private val isKnown = board.taken.isKnown
    val isEmpty: Boolean get() = parts.isEmpty() && removed.isEmpty() && isKnown

    fun write(writer: YamlWriter) {
        writer.list(REMOVED_HERE, removed) { (path, reference) ->
            item {
                text("symbol", path.toString())
                text("part", reference)
            }
        }
        if (!isKnown) writer.flag(NEVER_MATCHED, true)
    }
}

/** Writes what was otherwise [then], and is as [now] says since a person changed it on the board. */
internal fun YamlWriter.was(then: TakenPart, now: TakenPart) = section(WAS) {
    if (then.reference != now.reference) text("part", then.reference)
    if (then.source != now.source) text("footprint", then.source.toString())
    val names = (then.fields.keys + now.fields.keys).filter { then.fields[it] != now.fields[it] }.sorted()
    section("fields") { for (name in names) text(name, then.fields[name].orEmpty()) }
    val (fittedThen, othersThen) = then.attributes.partition { it == Footprint.Attribute.NOT_FITTED }
    val (fittedNow, othersNow) = now.attributes.partition { it == Footprint.Attribute.NOT_FITTED }
    if (fittedThen != fittedNow) flag("not fitted", fittedThen.isNotEmpty())
    if (othersThen.toSet() != othersNow.toSet()) {
        texts("leaves out", LEFT_OUT.filterValues { it in othersThen }.keys, isKeptEmpty = true)
    }
    section("pads") {
        for (number in now.pads.keys.sortedWith(NATURAL_ORDER)) {
            val nets = then.pads[number] ?: continue
            if (nets == now.pads[number]) continue
            if (nets.size == 1) text(number, nets[0]) else texts(number, nets, isKeptEmpty = true)
        }
    }
}

/** What [now] was before, as this says. */
internal fun YamlNode.was(now: TakenPart): TakenPart {
    var then = now
    entries { key, entry ->
        then = when (key) {
            "part" -> then.copy(reference = entry.text())
            "footprint" -> then.copy(source = LibraryId.parse(entry.text()) ?: LibraryId.NONE)
            "fields" -> then.copy(fields = (then.fields + entry.map { it.text() }).filterValues { it.isNotEmpty() })
            "not fitted" -> {
                val attributes = then.attributes - Footprint.Attribute.NOT_FITTED
                then.copy(attributes = if (entry.flag()) attributes + Footprint.Attribute.NOT_FITTED else attributes)
            }
            "leaves out" -> {
                val left = entry.texts().map { LEFT_OUT[it] ?: entry.fail("A part can't be left out of '$it'") }
                then.copy(attributes = then.attributes.filter { it == Footprint.Attribute.NOT_FITTED }.toSet() + left)
            }
            // A pad that is gone since has nothing to be compared with.
            "pads" -> then.copy(
                pads =
                then.pads + entry.map { if (it.isList) it.texts() else listOf(it.text()) }.filterKeys(then.pads::containsKey),
            )
            else -> entry.unknown(key)
        }
    }
    return then
}

/** The parts that were taken off the board by hand, with what they are called. */
internal fun YamlNode.removedHere(readPath: (YamlNode) -> UuidPath): Map<UuidPath, String> {
    val removed = LinkedHashMap<UuidPath, String>()
    items { item ->
        var path: UuidPath? = null
        var reference = ""
        item.entries { key, entry ->
            when (key) {
                "symbol" -> path = readPath(entry)
                "part" -> reference = entry.text()
                else -> entry.unknown(key)
            }
        }
        removed[path ?: item.fail("This needs the path of its symbol")] = reference
    }
    return removed
}
