package dittotrace.board

/** [name], or where that [isTaken] the first name with a higher number after it that is free: A_1 is followed by A_2. */
fun uniqueZoneName(name: String, isTaken: (String) -> Boolean): String {
    if (name.isEmpty() || !isTaken(name)) return name
    val number = name.substringAfterLast('_', "")
    val root = if (number.isNotEmpty() && number.all { it in '0'..'9' }) name.substringBeforeLast('_') else name
    return generateSequence(1) { it + 1 }.map { "${root}_$it" }.first { !isTaken(it) }
}
