package dittotrace.board.project

import dittotrace.board.Board
import dittotrace.board.files.readBoard
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.RuleFile
import dittotrace.board.rules.RuleFileFault
import dittotrace.board.view.BoardProject
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.expressions.Surroundings
import dittotrace.files.Json
import dittotrace.files.netClasses
import dittotrace.nets.NetClasses

/** A board with the rules its project has for it. Where the rule file has [ruleFaults] the rules are those of the settings alone. */
class OpenedBoard(val texts: BoardTexts, val rules: RuleBook, val ruleFaults: List<RuleFileFault>) {
    val board: Board get() = texts.board
}

/**
 * Opens the board file at [path] with the files of the same name beside it: the project and the rules. [read] gives null for a file
 * that is not there. Null where the board itself is missing.
 */
fun openBoard(path: String, world: Surroundings, variant: String = "", read: (path: String) -> ByteArray?): OpenedBoard? {
    val board = readBoard(read(path) ?: return null).value
    val base = path.removeSuffix(".kicad_pcb")
    val project = read("$base.kicad_pro")?.let { Json.parse(it.decodeToString()) as? Json.Object } ?: Json.Object(emptyMap())
    return openBoard(board, path, project, read("$base.kicad_dru")?.decodeToString(), world, variant)
}

/** A [board] under what its [project] file and its rule file say. */
fun openBoard(board: Board, path: String, project: Json.Object, rules: String?, world: Surroundings, variant: String = ""): OpenedBoard {
    val variables = project.members("text_variables").mapNotNull { (name, text) -> (text as? Json.Text)?.let { name to it.value } }.toMap()
    val name = path.substringAfterLast('/').removeSuffix(".kicad_pcb")
    val classes = (project["net_settings"] as? Json.Object)?.let(::netClasses) ?: NetClasses()
    lateinit var facts: BoardFacts
    val texts = BoardTexts(board, world, BoardProject(name, path, variables), variant) { facts.netClass(it).name }
    facts = BoardFacts(BoardView(texts), classes, componentClassRules(project, board))
    val file = rules?.let { text -> RuleFile.read(text.lines().joinToString("\n") { texts.filled(it) }, facts::layers) }
    val userRules = file?.takeIf { it.faults.isEmpty() }?.rules.orEmpty()
    return OpenedBoard(texts, RuleBook(facts, ruleSettings(project), userRules), file?.faults.orEmpty())
}
