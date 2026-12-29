package dittotrace.board.checks

import dittotrace.board.Board
import dittotrace.board.ItemKey
import dittotrace.board.Nets
import dittotrace.board.find
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.Rule
import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Severity
import dittotrace.model.Uuid

/**
 * What a report found, as text for a program that has the same board open and can't share memory with the one that checked it, as a page
 * and its worker. The two number things and nets each in their own way, so these go by their ids and names.
 */
internal class ReportText(private val book: RuleBook) {
    private val board: Board get() = book.facts.board
    private val rules: List<Rule> = book.rules

    fun write(found: List<Found>, work: BoardReport.Work): String {
        val numbers = HashMap<Rule, Int>().also { map -> rules.forEachIndexed { i, rule -> map[rule] = i } }
        val head = work.run { "$items $nets $pieces $wholeBoards" }
        return (listOf(head) + found.map { line(it, numbers) }).joinToString("\n")
    }

    private fun line(found: Found, numbers: Map<Rule, Int>): String = found.violation.run {
        val places = listOf(at) + listOfNotNull(span?.from, span?.to)
        listOf(
            "${found.check}",
            idOf(found.first),
            idOf(found.second),
            if (found.net > Nets.NONE) "=" + escaped(board.nets.name(found.net)) else "${found.net}",
            found.piece?.let(::nameOf).orEmpty(),
            "${found.layer.id} ${layer.id}",
            check.name,
            severity.name,
            escaped(text),
            items.joinToString(" ", transform = ::nameOf),
            ids.joinToString(" "),
            places.joinToString(" ") { "${it.x} ${it.y}" },
            rule?.let(numbers::get)?.toString().orEmpty(),
        ).joinToString("\t")
    }

    /** The id of what is under [handle], or the number itself where that stands for nothing on the board. */
    private fun idOf(handle: Int): String = if (handle < 0) "$handle" else board.items.find(handle)?.id?.toString() ?: "$NOTHING"

    /** Parts of footprints can have another order in the other program, so they go by their ids too. */
    private fun nameOf(key: ItemKey): String {
        val own = if (key.isWhole) null else board.items.find(key)?.id
        return "${idOf(key.handle)}/${key.part.name}/${key.index}/${own ?: ""}"
    }

    private val partsOf = HashMap<Pair<Int, ItemKey.Part>, Map<Uuid, Int>>()

    /** Where the parts of the footprint under [handle] are in their list. */
    private fun partsOf(handle: Int, part: ItemKey.Part): Map<Uuid, Int> = partsOf.getOrPut(handle to part) {
        generateSequence(0) { it + 1 }.map { board.items.find(ItemKey(handle, part, it)) }.takeWhile { it != null }
            .mapIndexed { i, item -> checkNotNull(item).id to i }.toMap()
    }

    private val handles: Map<Uuid, Int> get() = board.handles

    private val layers: Map<Int, Layer> by lazy { LayerSet.ALL.associateBy { it.id } }

    fun read(text: String): Pair<List<Found>, BoardReport.Work> {
        val lines = text.split('\n')
        val (items, nets, pieces, wholeBoards) = lines.first().split(' ').map { it.toInt() }
        return lines.drop(1).map { found(it.split('\t')) } to BoardReport.Work(items, nets, pieces, wholeBoards)
    }

    private fun found(words: List<String>): Found {
        val word = words.iterator()
        val check = word.next().toInt()
        val first = handleOf(word.next())
        val second = handleOf(word.next())
        val net = word.next().let { if (it.startsWith('=')) board.nets.find(unescaped(it.drop(1))) ?: Nets.NONE else it.toInt() }
        val piece = word.next().ifEmpty { null }?.let(::keyOf)
        val (pieceLayer, layer) = word.next().split(' ').map { layers[it.toInt()] ?: Layer.UNDEFINED }
        val kind = BoardCheck.valueOf(word.next())
        val severity = Severity.valueOf(word.next())
        val words = unescaped(word.next())
        val keys = word.next().parts().map(::keyOf)
        val ids = word.next().parts().map { checkNotNull(Uuid.parse(it)) }
        val places = word.next().parts().map { it.toInt() }.chunked(2) { (x, y) -> Point(x, y) }
        val rule = word.next().toIntOrNull()?.let(rules::getOrNull)
        val span = if (places.size > 1) Violation.Span(places[1], places[2]) else null
        val violation = Violation(kind, severity, words, keys, ids, places[0], layer, rule, span)
        return Found(check, first, second, net, violation, piece?.let { PieceAt(it, pieceLayer) })
    }

    private fun String.parts() = split(' ').filter { it.isNotEmpty() }

    private fun handleOf(name: String): Int = Uuid.parse(name)?.let(handles::get) ?: name.toIntOrNull() ?: NOTHING

    private fun keyOf(name: String): ItemKey {
        val (id, kind, index, own) = name.split('/')
        val handle = handleOf(id)
        val part = ItemKey.Part.valueOf(kind)
        val place = if (part == ItemKey.Part.WHOLE) null else Uuid.parse(own)?.let(partsOf(handle, part)::get)
        return ItemKey(handle, part, place ?: index.toInt())
    }

    private companion object {
        const val NOTHING = -1

        fun escaped(text: String) = text.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")

        fun unescaped(text: String) = ESCAPE.replace(text) {
            when (it.value[1]) {
                't' -> "\t"
                'n' -> "\n"
                else -> "\\"
            }
        }

        val ESCAPE = Regex("""\\.""")
    }
}
