package dittotrace.drawing.format

import dittotrace.syntax.SyntaxError

/** The file of a footprint or a symbol, called [name], that can not be read, and [reason]. */
class PartFileError(val name: String, val reason: String, cause: Throwable? = null) : Exception("$name: $reason", cause)

/** Gives what [read] makes of the file called [name], or stops with a [PartFileError] that names it. */
inline fun <T> readPartFile(name: String, read: () -> T): T = try {
    read()
} catch (error: SyntaxError) {
    throw PartFileError(name, error.message.orEmpty(), error)
}
