package dittotrace.drawing

import dittotrace.expressions.Dates
import dittotrace.expressions.Surroundings
import dittotrace.expressions.VariableText

/** What a title block answers when texts ask for its parts. [project] fills in the variables of the project they name. */
class TitleVariables(private val project: VariableText, private val surroundings: Surroundings) {
    /** What the variable [name] stands for by [block]; null where it is none of a title block's. */
    fun textOf(name: String, block: TitleBlock): String? = when (name) {
        "CURRENT_DATE" -> Dates.format(localTime().floorDiv(SECONDS_OF_DAY).toInt(), "YYYY-MM-DD")
        "CURRENT_TIME_HH_MM_SS", "CURRENT_TIME_LOCALE" -> Dates.formatTime(localTime().mod(SECONDS_OF_DAY), "HH:MM:SS")
        else -> partOf(name, block)?.let { part -> project.expanded(part).takeIf { it != "\${$name}" } }
    }

    private fun partOf(name: String, block: TitleBlock): String? = when (name) {
        "ISSUE_DATE" -> block.date
        "REVISION" -> block.revision
        "TITLE" -> block.title
        "COMPANY" -> block.company
        else -> if (COMMENT.matches(name)) block.comment(name.last().digitToInt()) else null
    }

    private fun localTime(): Long = surroundings.now().let { it + surroundings.clockOffset(it) }

    private companion object {
        const val SECONDS_OF_DAY = 86400L
        val COMMENT = Regex("COMMENT[1-9]")
    }
}
