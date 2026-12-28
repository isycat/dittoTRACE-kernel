package dittotrace.files

/** A table from a text file with [mark] between its cells, as CSV, by the titles in its first row. Capitals do not matter in titles. */
class SeparatedText(text: String, mark: Char = ',') {
    private val places: Map<String, Int>

    /** The rows below the titles. Rows without any text are left out. */
    val rows: List<Row>

    init {
        val all = cells(text.removePrefix("\uFEFF"), mark).filter { row -> row.any { it.isNotBlank() } }
        val titles = all.firstOrNull().orEmpty()
        places = titles.withIndex().reversed().associate { (i, title) -> title.trim().lowercase() to i }
        rows = all.drop(1).map(::Row)
    }

    fun has(title: String): Boolean = title.lowercase() in places

    inner class Row internal constructor(private val cells: List<String>) {
        /** What stands under the first of [titles] that has a text here; empty where none has. */
        operator fun get(vararg titles: String): String = titles.firstNotNullOfOrNull { title ->
            places[title.lowercase()]?.let(cells::getOrNull)?.trim()?.ifEmpty { null }
        }.orEmpty()
    }

    private companion object {
        fun cells(text: String, mark: Char): List<List<String>> {
            val rows = ArrayList<List<String>>()
            var row = ArrayList<String>()
            val cell = StringBuilder()
            var isQuoted = false
            var i = 0
            while (i < text.length) {
                val c = text[i++]
                when {
                    isQuoted && c == '"' && text.getOrNull(i) == '"' -> cell.append(text[i++])
                    c == '"' && (isQuoted || cell.isBlank()) -> isQuoted = !isQuoted
                    isQuoted -> cell.append(c)
                    c == mark || c == '\n' -> {
                        row += cell.toString()
                        cell.clear()
                        if (c == '\n') {
                            rows += row
                            row = ArrayList()
                        }
                    }
                    c != '\r' -> cell.append(c)
                }
            }
            row += cell.toString()
            rows += row
            return rows
        }
    }
}
