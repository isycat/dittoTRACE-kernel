package dittotrace.board.fabrication

import dittotrace.board.Footprint
import dittotrace.files.SeparatedText
import dittotrace.syntax.parseDouble

/** What a placement file can say of a part. */
enum class PlacementColumn { REFERENCE, VALUE, PACKAGE, X, Y, TURN, SIDE }

/** The columns of a placement file that is a table, with their titles, and how it is written. */
data class PlacementLayout(val columns: List<Pair<PlacementColumn, String>>, val front: String = "top", val back: String = "bottom") {
    companion object {
        val USUAL: PlacementLayout = PlacementLayout(
            listOf(
                PlacementColumn.REFERENCE to "Ref",
                PlacementColumn.VALUE to "Val",
                PlacementColumn.PACKAGE to "Package",
                PlacementColumn.X to "PosX",
                PlacementColumn.Y to "PosY",
                PlacementColumn.TURN to "Rot",
                PlacementColumn.SIDE to "Side",
            ),
        )
    }
}

/**
 * Turns parts by [turn] degrees against the clock, and moves them by [right] and [up] in millimetres as they lie unturned and seen from
 * their own side. A placement file says how a part is turned from how it lies in its tape, which each assembly house sees its own way
 * and no footprint knows. [pattern] is looked for in the name of the footprint, or is the whole number of the part where it [isForNumber].
 */
data class PlacementCorrection(
    val pattern: String,
    val turn: Double,
    val right: Double = 0.0,
    val up: Double = 0.0,
    val isForNumber: Boolean = false,
) {
    private val expression = if (isForNumber) null else runCatching { Regex(pattern) }.getOrNull()

    /** False where the pattern is no regular expression. */
    val isRight: Boolean get() = isForNumber || expression != null

    internal fun suits(footprint: Footprint, number: String) =
        if (isForNumber) number.equals(pattern, ignoreCase = true) else expression?.containsMatchIn(footprint.source.name) == true

    companion object {
        /**
         * Reads a list of corrections as plug-ins of KiCad for JLCPCB keep them. Null where [text] is none, or where a row of it cannot be
         * read, as a part that is turned wrongly by half a list is worse than none.
         */
        fun read(text: String): List<PlacementCorrection>? {
            val table = SeparatedText(text)
            if (PATTERNS.none(table::has) || TURNS.none(table::has)) return null
            val read = table.rows.map(::correction)
            // The plug-in that calls it an offset counts downwards.
            val isDownwards = table.has("Offset Y")
            return read.filterNotNull().takeIf { it.size == read.size }?.map { if (isDownwards) it.copy(up = 0.0 - it.up) else it }
        }

        private fun correction(row: SeparatedText.Row): PlacementCorrection? {
            val texts = listOf(row[TURNS[0], TURNS[1]], row["Delta X", "Offset X"], row["Delta Y", "Offset Y"])
            val numbers = texts.mapNotNull { if (it.isEmpty()) 0.0 else it.takeIf(NUMBER::matches)?.let(::parseDouble) }
            val pattern = row[PATTERNS[0], PATTERNS[1], PATTERNS[2]]
            if (pattern.isEmpty() || numbers.size != texts.size) return null
            return PlacementCorrection(pattern, numbers[0], numbers[1], numbers[2]).takeIf { it.isRight }
        }

        private val NUMBER = Regex("[-+]?[0-9]*\\.?[0-9]+")
        private val PATTERNS = listOf("Regex To Match", "Pattern", "Footprint pattern")
        private val TURNS = listOf("Rotation", "Correction")
    }
}
