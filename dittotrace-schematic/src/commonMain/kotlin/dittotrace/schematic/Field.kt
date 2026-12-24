package dittotrace.schematic

import dittotrace.drawing.StyledText
import dittotrace.geometry.Point

/** What a field is for. All but [USER] have a name of their own. */
enum class FieldKind(val fixedName: String?) {
    REFERENCE("Reference"),
    VALUE("Value"),
    FOOTPRINT("Footprint"),
    DATASHEET("Datasheet"),
    DESCRIPTION("Description"),
    INTERSHEET_REFERENCES("Intersheetrefs"),
    SHEET_NAME("Sheetname"),
    SHEET_FILE("Sheetfile"),
    REFERENCE_SUFFIX("Reference Suffix"),
    USER(null),
    ;

    companion object {
        val OF_SYMBOLS: List<FieldKind> = listOf(REFERENCE, VALUE, FOOTPRINT, DATASHEET, DESCRIPTION)
    }
}

/** A named text that belongs to a symbol, a sheet or a label. */
data class Field(
    val kind: FieldKind,
    val name: String,
    val content: StyledText,
    val at: Point = Point.ZERO,
    val isPrivate: Boolean = false,
    val isVisible: Boolean = true,
    val isNameShown: Boolean = false,
    val canAutoplace: Boolean = true,
    val properties: Map<String, String> = emptyMap(),
) {
    val text: String get() = content.text

    fun withText(text: String): Field = if (text == content.text) this else copy(content = content.copy(text = text))
}

fun List<Field>.find(kind: FieldKind): Field? = find { it.kind == kind }

fun List<Field>.named(name: String): Field? = find { it.name == name }

/** These with those of fixed names first, in the order of [FieldKind]. */
fun List<Field>.fixedFirst(): List<Field> = sortedBy { it.kind }

/**
 * Whether one item cannot have fields of both names. Names that its fields of the [fixed] kinds have are the same in capitals
 * and in small letters, any other names are not.
 */
fun areSameField(first: String, second: String, fixed: Set<FieldKind>): Boolean =
    first == second || (first.equals(second, ignoreCase = true) && fixed.any { it.fixedName.equals(first, ignoreCase = true) })
