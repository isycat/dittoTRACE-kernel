package dittotrace.model

/** The [path] without `.` and `..` steps, where it can do without. */
fun normalizedPath(path: String): String {
    val steps = mutableListOf<String>()
    for (step in path.split('/')) {
        when {
            step == "." || (step.isEmpty() && steps.isNotEmpty()) -> Unit
            step == ".." && steps.isNotEmpty() && steps.last() !in listOf("", "..") -> steps.removeLast()
            else -> steps += step
        }
    }
    return steps.joinToString("/").let { if (path.startsWith("/")) it else it.removePrefix("/") }
}

/** The file that [path] names where it stands in a file of the folder [base]. */
fun pathFrom(base: String, path: String): String {
    val text = path.replace('\\', '/')
    val isAbsolute = text.startsWith("/") || DRIVE.matches(text)
    return normalizedPath(if (isAbsolute || base.isEmpty()) text else "$base/$text")
}

private val DRIVE = Regex("[A-Za-z]:/.*")
