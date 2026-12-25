package dittotrace.board.checks

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.files.readBoard
import dittotrace.board.find
import dittotrace.board.project.openBoard
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.RuleFile
import dittotrace.board.rules.RuleSettings
import dittotrace.board.rules.layers
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.zones.ZoneFiller
import dittotrace.expressions.Surroundings
import dittotrace.files.Json
import dittotrace.files.fill
import dittotrace.model.Severity
import dittotrace.model.Uuid
import dittotrace.nets.NetClasses
import dittotrace.testkit.kicadFile
import dittotrace.testkit.kicadText

internal const val MM = 1_000_000

internal object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

/** A board of KiCad's tests at [path] from `qa/data/pcbnew`, with the project and the rules beside it where there are any. */
internal class KicadCase(private val path: String) {
    val board: Board = readBoard(kicadFile("$FOLDER$path.kicad_pcb")).value
    private val project = text("kicad_pro")?.let { Json.parse(it) as Json.Object } ?: Json.Object(emptyMap())
    val rules: String? = text("kicad_dru")

    private fun text(ending: String): String? = runCatching { kicadText("$FOLDER$path.$ending") }.getOrNull()

    /** The rules for this board, or for another state of it, with nothing known from any other. Without [rules] it has its own. */
    fun book(board: Board = this.board, rules: String? = this.rules): RuleBook =
        openBoard(board, "$path.kicad_pcb", project, rules, StillWorld).rules
}

internal const val FOLDER = "qa/data/pcbnew/"

internal fun kicadBook(path: String, change: (Board) -> Board = { it }): RuleBook = KicadCase(path).let { it.book(change(it.board)) }

private fun facts(board: Board, classes: NetClasses = NetClasses()) = BoardFacts(BoardView(BoardTexts(board, StillWorld)), classes)

/** A board of [copper] copper layers and what [items] says in the words of a board file. */
internal fun book(
    items: String,
    settings: RuleSettings = RuleSettings(),
    classes: NetClasses = NetClasses(),
    rules: String = "",
    copper: Int = 4,
    change: (Board) -> Board = { it },
): RuleBook {
    val text = "(kicad_pcb (version 20261217) (generator \"test\") (layers ${layers(copper)}) $items)"
    val facts = facts(change(readBoard(text.encodeToByteArray()).value), classes)
    val user = if (rules.isEmpty()) emptyList() else RuleFile.read("(version 1) $rules", facts::layers).rules
    return RuleBook(facts, settings, user)
}

private fun layers(copper: Int): String {
    val inner = (1..copper - 2).joinToString("") { "(${2 * it + 2} \"In$it.Cu\" signal) " }
    return "(0 \"F.Cu\" signal) $inner(2 \"B.Cu\" signal) (1 \"F.Mask\" user) (3 \"B.Mask\" user) (5 \"F.SilkS\" user) " +
        "(7 \"B.SilkS\" user) (25 \"Edge.Cuts\" user) (31 \"F.CrtYd\" user) (29 \"B.CrtYd\" user)"
}

internal fun RuleBook.report(surroundings: BoardSurroundings = BoardSurroundings()): BoardReport = BoardReport.of(this, surroundings)

internal fun BoardReport.of(vararg checks: BoardCheck): List<Violation> = violations.filter { it.check in checks }

/** These rules with other severities for some checks. */
internal fun RuleBook.with(severities: Map<BoardCheck, Severity>): RuleBook =
    RuleBook(facts, settings.copy(severities = settings.severities + severities), userRules)

/** What [checks] find, taken as errors. */
internal fun RuleBook.faults(vararg checks: BoardCheck): List<Violation> {
    val severities = BoardCheck.entries.associateWith { if (it in checks) Severity.ERROR else Severity.IGNORED }
    return RuleBook(facts, settings.copy(severities = severities), userRules).report().violations
}

/** The same rules for the board with its zones filled. */
internal fun RuleBook.filled(): RuleBook = after(ZoneFiller(this).fill().board)

internal val RuleBook.board: Board get() = facts.board

internal fun RuleBook.item(id: String): PlacedItem = item(Uuid.parse(id)!!)

internal fun RuleBook.item(id: Uuid): PlacedItem {
    var found: PlacedItem? = null
    facts.view.forEach { item ->
        for (part in listOf(item) + (item as? FootprintItem)?.parts.orEmpty()) if (part.item.id == id) found = part
    }
    return checkNotNull(found) { "no item $id" }
}

/** The reference of the footprint that the item called [key] is, or is in. */
internal fun RuleBook.referenceOf(key: ItemKey): String? = (board.items.find(key.handle) as? Footprint)?.reference
