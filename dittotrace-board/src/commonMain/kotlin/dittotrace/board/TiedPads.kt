package dittotrace.board

/** Which group of tied pads each pad number is in. */
fun Footprint.tieGroups(): Map<String, Int> {
    val known = pads.mapTo(HashSet()) { it.number }
    val groups = HashMap<String, Int>()
    netTies.forEachIndexed { i, tie -> padNumbers(tie).filter { it in known }.forEach { groups[it] = i } }
    return groups
}

/** The pad numbers in a text such as `1, 2`. A comma that is part of a number has a backslash before it. */
fun padNumbers(text: String): List<String> {
    val numbers = ArrayList<String>()
    val number = StringBuilder()
    var isEscaped = false
    for (c in text) {
        when {
            isEscaped -> number.append(c)
            c == ',' -> {
                numbers += number.toString().trim()
                number.clear()
            }
            c != '\\' -> number.append(c)
        }
        isEscaped = !isEscaped && c == '\\'
    }
    return (numbers + number.toString().trim()).filter { it.isNotEmpty() }
}
