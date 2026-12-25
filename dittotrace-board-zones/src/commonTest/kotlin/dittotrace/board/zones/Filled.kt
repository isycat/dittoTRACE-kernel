package dittotrace.board.zones

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Zone
import dittotrace.board.ZoneFill
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.files.readBoard
import dittotrace.board.project.openBoard
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.RuleSettings
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.board.view.PadItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.expressions.Surroundings
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.deflate
import dittotrace.geometry.inflate
import dittotrace.model.Layer
import dittotrace.nets.NetClasses
import dittotrace.testkit.kicadFile
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

internal const val MM = 1_000_000
internal const val SQUARE_MM = 1e12
internal const val FINE = 5_000

internal object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

/** A board of KiCad's tests with the project and the rules that are there too, after [change]. */
internal fun kicadBook(name: String, vararg endings: String, change: (Board) -> Board = { it }): RuleBook {
    val opened = openBoard("qa/data/pcbnew/$name.kicad_pcb", StillWorld) { path ->
        if (path.endsWith(".kicad_pcb") || path.substringAfterLast(".kicad_") in endings) kicadFile(path) else null
    }
    val rules = assertNotNull(opened).rules
    val board = change(rules.facts.board)
    return if (board === rules.facts.board) rules else RuleBook(facts(board, rules.facts.netClasses), rules.settings, rules.userRules)
}

private fun facts(board: Board, classes: NetClasses = NetClasses()) = BoardFacts(BoardView(BoardTexts(board, StillWorld)), classes)

/** A board of four copper layers and what [items] says in the words of a board file. */
internal fun book(items: String, settings: RuleSettings = RuleSettings(), classes: NetClasses = NetClasses()): RuleBook {
    val layers = "(0 \"F.Cu\" signal) (4 \"In1.Cu\" signal) (6 \"In2.Cu\" signal) (2 \"B.Cu\" signal) (5 \"F.SilkS\" user)"
    val text = "(kicad_pcb (version 20261217) (generator \"test\") (layers $layers) $items)"
    return RuleBook(facts(readBoard(text.encodeToByteArray()).value, classes), settings)
}

/** A zone as a board file has it; [corners] are in millimetres. */
internal fun zoneText(corners: String, net: String = "", layer: String = "F.Cu", more: String = "", fill: String = ""): String {
    val points = corners.split(", ").joinToString(" ") { "(xy $it)" }
    val ofNet = if (net.isEmpty()) "" else "(net \"$net\")"
    return "(zone $ofNet (layer \"$layer\") (uuid \"${nextId()}\") $more (fill yes $fill) (polygon (pts $points)))"
}

private var ids = 0

internal fun nextId(): String = "00000000-0000-0000-0000-" + (++ids).toString().padStart(12, '0')

/** A board after its zones were filled. */
internal class Filled(val book: RuleBook) {
    val result: ZoneFiller.Result = ZoneFiller(book).fill()
    val board: Board = result.board
    private val view = BoardView(BoardTexts(board, StillWorld))
    val connectivity: Connectivity by lazy { Connectivity.of(board) }
    val zones: List<ZoneItem> = buildList { view.forEach { if (it is ZoneItem && it.parent == null) add(it) } }
    val areas: List<ZoneItem> get() = zones.filter { it.isRuleArea }
    val copper: List<ZoneItem> get() = zones.filter { !it.isRuleArea }
    val pads: List<PadItem> = buildList { view.forEach { if (it is PadItem) add(it) } }
    val vias: List<ViaItem> = buildList { view.forEach { if (it is ViaItem) add(it) } }
    val judge: Judge = Judge(book)

    fun zone(net: String, layer: Layer = Layer.FRONT_COPPER): ZoneItem = zones.first { netOf(it) == net && layer in it.layers }

    fun named(name: String): ZoneItem = zones.single { it.item.name == name }

    fun netOf(zone: ZoneItem): String = board.nets.name(zone.net)

    /** Calls [action] with each fill that is not empty. */
    inline fun forEachFill(action: (ZoneItem, Layer, PolygonSet) -> Unit) {
        for ((zone, layer) in copper.flatMap { zone -> zone.layers.map { zone to it } }) {
            val fill = zone.fill(layer)
            if (fill.isNotEmpty()) action(zone, layer, fill)
        }
    }

    /** Checks that no piece of a fill gets much smaller where all that is too narrow is taken away. */
    fun checkWidths() {
        var count = 0
        forEachFill { zone, layer, fill ->
            val half = zone.item.style.minWidth / 2 - 1000
            if (half <= 1000) return@forEachFill
            for (piece in ZoneFill(fill).pieces.map { it.area }) {
                val opened = piece.copy()
                opened.deflate(half, CornerStyle.CHAMFERED, FINE)
                opened.inflate(half, CornerStyle.ROUNDED, FINE, mergeTouching = true)
                assertTrue(piece.area - opened.area < piece.area / 100, "${netOf(zone)} ${layer.fileName}")
                count++
            }
        }
        assertTrue(count > 0)
    }

    /** How many connections are still to be made. */
    fun gapCount(): Int = gapCount(connectivity)
}

internal fun gapCount(connectivity: Connectivity): Int {
    var count = 0
    connectivity.board.nets.table.forEach { net, _ -> count += connectivity.wiring(net).gaps.size }
    return count
}

internal fun ZoneItem.fill(layer: Layer = Layer.FRONT_COPPER): PolygonSet = item.fills[layer]?.polygons ?: PolygonSet()

/** This board with each zone [changed]. */
internal fun Board.withZones(changed: (Zone) -> Zone): Board = edited {
    this@withZones.items.forEach { handle, item -> if (item is Zone) set(handle, changed(item) as BoardItem) }
}
