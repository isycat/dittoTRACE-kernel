package dittotrace.board.view

import dittotrace.board.Barcode
import dittotrace.board.Board
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.TableBody
import dittotrace.drawing.FontSource
import dittotrace.drawing.TitleVariables
import dittotrace.expressions.Evaluator
import dittotrace.expressions.Surroundings
import dittotrace.expressions.VariableSource
import dittotrace.expressions.VariableText
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.model.unescaped

/** What the texts of a board can ask about the project it is in. */
data class BoardProject(val name: String = "", val file: String = "", val variables: Map<String, String> = emptyMap())

/** The texts of a board as they read, with their variables filled in as [variant] has them. */
class BoardTexts(
    val board: Board,
    private val surroundings: Surroundings,
    val project: BoardProject = BoardProject(),
    val variant: String = "",
    val fonts: FontSource = FontSource.NONE,
    /** The unit of dimensions that leave it to the program. */
    val unit: Dimension.Unit = Dimension.Unit.MILLIMETRE,
    private val netClass: (net: Int) -> String = { "" },
) {
    private val evaluator = Evaluator(surroundings)
    private val title = TitleVariables(VariableText(evaluator, project.variables::get), surroundings)

    private val byReference by lazy(LazyThreadSafetyMode.PUBLICATION) {
        HashMap<String, Footprint>().also { map -> board.all<Footprint>().forEach { map.getOrPut(it.reference.uppercase()) { it } } }
    }

    /** Whether what a variable stands for can have variables again, so that a text does not show all that it asks about. */
    internal val hasNestedVariables: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val title = with(board.titleBlock) { listOf(date, revision, title, company) + (1..COMMENTS).map(::comment) }
        (title + board.variables.values + board.variants.values + project.variables.values).any(VariableText::hasVariables)
    }

    /** These texts for a later state of the board. */
    fun of(board: Board): BoardTexts = BoardTexts(board, this)

    private constructor(board: Board, other: BoardTexts) : this(
        board,
        other.surroundings,
        other.project,
        other.variant,
        other.fonts,
        other.unit,
        other.netClass,
    )

    /**
     * The [text] of something on [layer] of the board or of [footprint], as it reads. A backslash that keeps a variable from being
     * filled in is not seen, unless [showsEscapes].
     */
    fun shown(text: String, layer: Layer, footprint: Footprint? = null, showsEscapes: Boolean = false): String =
        VariableText.withoutMarks(filled(unescaped(text), layer, footprint, variant, 0), showsEscapes)

    /** The [text] of a drawing sheet about the board, where [program] is the name of the program that shows it. */
    fun shownOnFrame(text: String, program: String, showsEscapes: Boolean = false): String {
        val source = VariableSource { name ->
            when (name) {
                "KICAD_VERSION" -> program
                "PAPER" -> board.paper.size.label
                "LAYER" -> ""
                "#", "##" -> "1"
                "SHEETNAME" -> ""
                "SHEETPATH" -> "/"
                else -> boardVariable(name, variant, 1)
            }
        }
        return VariableText.withoutMarks(VariableText(evaluator, source).resolved(text), showsEscapes)
    }

    /** This [text] of a file about the board with its variables filled in, and those that stand for nothing left as they are. */
    fun filled(text: String): String = VariableText(evaluator) { name ->
        boardVariable(name, variant, 0)?.takeIf { !it.startsWith("<Unresolved") }
    }.resolved(text)

    /** What the field [name] of [footprint] reads. */
    fun shown(footprint: Footprint, field: FootprintField, showsEscapes: Boolean = false): String =
        VariableText.withoutMarks(fieldText(footprint, field, variant, 0), showsEscapes)

    /** The [text] in the cell at [row] and [column] of a table. */
    fun shownInCell(text: String, layer: Layer, row: Int, column: Int, showsEscapes: Boolean = false): String {
        val source = VariableSource { name ->
            when (name) {
                "ROW" -> (row + 1).toString()
                "COL" -> (column + 1).toString()
                "ADDR" -> columnLetters(column) + (row + 1)
                "LAYER" -> board.layers.name(layer)
                else -> boardVariable(name, variant, 1)
            }
        }
        return VariableText.withoutMarks(VariableText(evaluator, source).resolved(unescaped(text)), showsEscapes)
    }

    private fun filled(text: String, layer: Layer, footprint: Footprint?, variant: String, depth: Int): String {
        if (depth >= DEEPEST || !VariableText.hasVariables(text)) return text
        val source = VariableSource { name ->
            when {
                name == "LAYER" -> board.layers.name(layer)
                footprint != null -> variable(name, footprint, variant, depth + 1)
                else -> boardVariable(name, variant, depth + 1)
            }
        }
        return VariableText(evaluator, source).resolved(text)
    }

    /** A variant's own text for a field is taken as it is, without filling in variables. */
    private fun fieldText(footprint: Footprint, field: FootprintField, variant: String, depth: Int): String {
        val varied = if (variant.isEmpty()) null else footprint.variant(variant)?.fields?.get(field.name)
        return if (varied != null) unescaped(varied) else filled(unescaped(field.value), field.text.layer, footprint, variant, depth)
    }

    /** What the variable [name] stands for in a text of [footprint]; null where it stands for nothing. */
    fun variable(name: String, footprint: Footprint): String? = variable(name, footprint, variant, 0)

    /** What the variable [name] stands for in a text of the board itself. */
    fun variable(name: String): String? = boardVariable(name, variant, 0)

    private fun variable(name: String, footprint: Footprint, variant: String, depth: Int): String? {
        val varied = footprint.variant(variant)
        fun told(isSo: Boolean, words: String) = if (isSo) words else ""
        return when (name) {
            "REFERENCE" -> namedField(FootprintField.REFERENCE, footprint, variant, depth).orEmpty()
            "VALUE" -> namedField(FootprintField.VALUE, footprint, variant, depth).orEmpty()
            "LAYER" -> board.layers.name(footprint.layer)
            "FOOTPRINT_LIBRARY" -> footprint.source.library
            "FOOTPRINT_NAME" -> footprint.source.name
            "EXCLUDE_FROM_BOM" -> told(varied?.isNotInBom ?: (Footprint.Attribute.NOT_IN_BOM in footprint), "Excluded from BOM")
            "EXCLUDE_FROM_POS_FILES" -> told(
                varied?.isNotInPositionFiles ?: (Footprint.Attribute.NOT_IN_POSITION_FILES in footprint),
                "Excluded from position files",
            )
            "EXCLUDE_FROM_BOARD" -> ""
            "EXCLUDE_FROM_SIM" ->
                told(varied?.isNotInSimulation ?: (Footprint.Attribute.NOT_IN_SIMULATION in footprint), "Excluded from simulation")
            "DNP" -> told(varied?.isNotFitted ?: (Footprint.Attribute.NOT_FITTED in footprint), "DNP")
            else -> aboutPad(name, footprint) ?: namedField(name, footprint, variant, depth) ?: boardVariable(name, variant, depth + 1)
        }
    }

    private fun namedField(name: String, footprint: Footprint, variant: String, depth: Int): String? {
        val field = footprint.field(name) ?: footprint.fields.find { it.name.equals(name, ignoreCase = true) } ?: return null
        return fieldText(footprint, field, variant, depth)
    }

    /** Answers `NET_NAME(3)` and the like, which ask about a pad by its number. */
    private fun aboutPad(name: String, footprint: Footprint): String? {
        val question = name.substringBefore('(', "")
        if (question !in PAD_QUESTIONS) return null
        val number = name.substringAfter('(').substringBeforeLast(')')
        val pad = footprint.pads.find { it.number == number } ?: return null
        return when (question) {
            "SHORT_NET_NAME" -> board.nets.name(pad.net).substringAfterLast('/')
            "NET_NAME" -> board.nets.name(pad.net)
            "NET_CLASS" -> netClass(pad.net)
            else -> pad.pinName
        }
    }

    private fun boardVariable(name: String, variant: String, depth: Int): String? {
        if (':' in name) return elsewhere(name.substringBefore(':'), name.substringAfter(':'), variant, depth)
        return when (name) {
            "FILENAME" -> project.file.substringAfterLast('/')
            "FILEPATH" -> project.file
            "VARIANT" -> variant
            "VARIANT_DESC" -> board.variants[variant].orEmpty()
            "PROJECTNAME" -> project.name
            else -> title.textOf(name, board.titleBlock) ?: project.variables[name] ?: board.variables[name]
        }
    }

    private fun elsewhere(target: String, question: String, variant: String, depth: Int): String {
        val named = Uuid.parse(target)?.let { board.handles[it] }?.let(board.items::find) as? Footprint
        val footprint = named ?: byReference[target.uppercase()]
        val answer = if (footprint == null || depth >= DEEPEST) null else variable(question, footprint, variant, depth + 1)
        return answer ?: "<Unresolved: ${named?.reference ?: target}:$question>"
    }

    private companion object {
        const val DEEPEST = 10
        const val COMMENTS = 9
        val PAD_QUESTIONS = setOf("SHORT_NET_NAME", "NET_NAME", "NET_CLASS", "PIN_NAME")
    }
}

/** The letters of a column as spreadsheets count them: Z is followed by AA. */
private fun columnLetters(column: Int): String {
    val letters = StringBuilder()
    var rest = column
    do {
        letters.append('A' + rest % LETTERS)
        rest = rest / LETTERS - 1
    } while (rest >= 0)
    return letters.reverse().toString()
}

private const val LETTERS = 26
