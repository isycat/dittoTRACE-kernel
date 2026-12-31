package dittotrace.schematic

import dittotrace.model.referencePrefix
import dittotrace.model.unescaped

/** Why a field of [kind] cannot be [text], or null where it can. */
fun faultInField(kind: FieldKind, text: String): String? {
    val plain = if (kind == FieldKind.REFERENCE_SUFFIX) fullyUnescaped(text) else text
    val wrong = "\r\n\t${FORBIDDEN[kind].orEmpty()}".filter { it in plain }
    return when {
        plain.isEmpty() && kind == FieldKind.SHEET_NAME -> "A sheet must have a name."
        plain.isEmpty() && kind == FieldKind.SHEET_FILE -> "A sheet must have a file."
        plain.isEmpty() && kind == FieldKind.REFERENCE -> "A reference cannot be empty."
        wrong.isNotEmpty() -> "This field cannot have ${wrong.map(::nameOf).joinToString(" or ")} in it."
        kind == FieldKind.REFERENCE && "\${" in plain -> "A reference cannot have variables in it."
        kind == FieldKind.REFERENCE && referencePrefix(plain).isEmpty() -> "A reference must start with a letter."
        kind == FieldKind.REFERENCE_SUFFIX && plain.firstOrNull() in '0'..'9' -> "A reference suffix cannot start with a digit."
        else -> null
    }
}

private val FORBIDDEN = mapOf(FieldKind.REFERENCE to " ", FieldKind.SHEET_NAME to "/", FieldKind.REFERENCE_SUFFIX to " ?,")

private fun nameOf(c: Char) = when (c) {
    '\r' -> "a carriage return"
    '\n' -> "a line feed"
    '\t' -> "a tab"
    ' ' -> "a space"
    else -> "'$c'"
}

/** Text that is escaped twice is still escaped where it is shown. */
private tailrec fun fullyUnescaped(text: String): String {
    val once = unescaped(text)
    return if (once == text) text else fullyUnescaped(once)
}
