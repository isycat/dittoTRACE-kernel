package dittotrace.board.fabrication

/** A file that was made, by the name it has beside the others. */
class ExportedFile(val name: String, val content: ByteArray) {
    constructor(name: String, text: String) : this(name, text.encodeToByteArray())

    override fun toString(): String = name
}

/** What files say of how they came to be. */
data class ExportStamp(
    /** The time with its zone, as `2026-01-31T12:00:00+01:00`. */
    val time: String,
    val version: String,
    val vendor: String = "ditto",
    val application: String = "dittoTRACE",
)

/** A file name made of the name of the board and [suffix], which has none of the characters that systems refuse. */
internal fun fileName(board: String, suffix: String, extension: String): String =
    board + "-" + suffix.map { if (it in REFUSED) '_' else it }.joinToString("") + "." + extension

private const val REFUSED = "*?\"<>|\\/:%."
