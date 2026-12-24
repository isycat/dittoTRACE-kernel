package dittotrace.board.checks

import dittotrace.board.Board
import dittotrace.board.files.readBoard
import dittotrace.board.project.openBoard
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.RuleFile
import dittotrace.board.rules.RuleSettings
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.expressions.Surroundings
import dittotrace.files.Json
import dittotrace.model.Severity
import dittotrace.nets.NetClasses
import dittotrace.testkit.kicadFile
import dittotrace.testkit.kicadText

internal const val MM = 1_000_000

internal object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

/** A board of KiCad's tests at [path] from the root of its sources, with those of the project and the rules that [endings] name. */
internal class KicadCase(private val path: String, vararg endings: String) {
    val board: Board = readBoard(kicadFile("$path.kicad_pcb")).value
    private val project = if ("pro" in endings) Json.parse(kicadText("$path.kicad_pro")) as Json.Object else Json.Object(emptyMap())
    private val rules = if ("dru" in endings) kicadText("$path.kicad_dru") else null

    /** The rules for this board, or for another state of it, with nothing known from any other. */
    fun book(board: Board = this.board): RuleBook = openBoard(board, "$path.kicad_pcb", project, rules, StillWorld).rules
}

internal fun kicadBook(path: String, vararg endings: String, change: (Board) -> Board = { it }): RuleBook =
    KicadCase(path, *endings).let { it.book(change(it.board)) }

private fun facts(board: Board, classes: NetClasses = NetClasses()) = BoardFacts(BoardView(BoardTexts(board, StillWorld)), classes)

/** A board of four copper layers and what [items] says in the words of a board file. */
internal fun book(
    items: String,
    settings: RuleSettings = RuleSettings(),
    classes: NetClasses = NetClasses(),
    rules: String = "",
): RuleBook {
    val text = "(kicad_pcb (version 20261217) (generator \"test\") (layers $LAYERS) $items)"
    val facts = facts(readBoard(text.encodeToByteArray()).value, classes)
    val user = if (rules.isEmpty()) emptyList() else RuleFile.read("(version 1) $rules", facts::layers).rules
    return RuleBook(facts, settings, user)
}

internal const val LAYERS = "(0 \"F.Cu\" signal) (4 \"In1.Cu\" signal) (6 \"In2.Cu\" signal) (2 \"B.Cu\" signal) (1 \"F.Mask\" user) " +
    "(3 \"B.Mask\" user) (5 \"F.SilkS\" user) (7 \"B.SilkS\" user) (25 \"Edge.Cuts\" user) (31 \"F.CrtYd\" user) (29 \"B.CrtYd\" user)"

internal fun RuleBook.report(surroundings: BoardSurroundings = BoardSurroundings()): BoardReport = BoardReport.of(this, surroundings)

internal fun BoardReport.of(vararg checks: BoardCheck): List<Violation> = violations.filter { it.check in checks }

/** These rules with other severities for some checks. */
internal fun RuleBook.with(vararg severities: Pair<BoardCheck, Severity>): RuleBook =
    RuleBook(facts, settings.copy(severities = settings.severities + severities), userRules)
