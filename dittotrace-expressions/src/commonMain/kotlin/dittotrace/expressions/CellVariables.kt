package dittotrace.expressions

private const val LETTERS = 26

/**
 * The variables that only the cell in a [row] and a [column] of a table has: `ROW`, `COL`, `ADDR`, and `CELL("B2")` or
 * `CELL(2, 1)` for what another cell says. Rows and columns count from 0, and addresses name columns by letters.
 */
class CellVariables(
    private val row: Int,
    private val column: Int,
    private val rowCount: Int,
    private val columnCount: Int,
    private val textAt: (row: Int, column: Int) -> String,
) {
    fun textOf(name: String): String? = when {
        name == "ROW" -> "$row"
        name == "COL" -> "$column"
        name == "ADDR" -> address(row, column)
        name.startsWith("CELL(") && name.endsWith(")") -> other(name.substring("CELL(".length, name.length - 1).trim())
        else -> null
    }

    private fun other(asked: String): String {
        val isAddress = asked.length > 1 && asked.startsWith('"') && asked.endsWith('"')
        val isPair = !isAddress && ',' in asked
        val address = asked.removeSurrounding("\"")
        val place = if (isAddress) {
            place(address)
        } else if (isPair) {
            pair(asked)
        } else {
            null
        }
        return when {
            place != null -> textOfPlace(place.first, place.second, asked)
            isAddress -> "<Unresolved: Invalid cell address: $address>"
            isPair -> "<Unresolved: Invalid cell coordinates: $asked>"
            else -> "<Unresolved: Invalid CELL() syntax: $asked>"
        }
    }

    private fun pair(asked: String): Pair<Int, Int>? {
        val row = asked.substringBefore(',').trim().toIntOrNull() ?: return null
        val column = asked.substringAfter(',').trim().toIntOrNull() ?: return null
        return row to column
    }

    private fun textOfPlace(toRow: Int, toColumn: Int, asked: String): String {
        if (toRow in 0 until rowCount && toColumn in 0 until columnCount) return textAt(toRow, toColumn)
        return "<Unresolved: Cell ${if (toRow >= 0 && toColumn >= 0) address(toRow, toColumn) else asked} not found>"
    }

    companion object {
        /** `A0` for the first cell, `AA3` for the one in the fourth row and the column after Z. */
        fun address(row: Int, column: Int): String {
            var name = ""
            var left = column
            while (left >= 0) {
                name = 'A' + left % LETTERS + name
                left = left / LETTERS - 1
            }
            return "$name$row"
        }

        /** The row and the column of an [address]; null where it is none. */
        fun place(address: String): Pair<Int, Int>? {
            val letters = address.takeWhile { it in 'A'..'Z' || it in 'a'..'z' }
            val row = address.substring(letters.length).toIntOrNull()
            if (letters.isEmpty() || row == null) return null
            val column = letters.fold(0L) { sum, c -> minOf(sum * LETTERS + (c.uppercaseChar() - 'A') + 1, Int.MAX_VALUE.toLong()) } - 1
            return row to column.toInt()
        }
    }
}
