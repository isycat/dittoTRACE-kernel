package dittotrace.schematic.files

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.currentName
import dittotrace.files.effects
import dittotrace.files.flag
import dittotrace.files.flagOrBare
import dittotrace.files.int
import dittotrace.files.lists
import dittotrace.files.onlyAngle
import dittotrace.files.onlyFlag
import dittotrace.files.point
import dittotrace.files.properties
import dittotrace.files.property
import dittotrace.files.text
import dittotrace.files.unexpected
import dittotrace.geometry.Point
import dittotrace.model.withBracedOverbars
import dittotrace.netlist.text
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.int
import dittotrace.syntax.list

/** The size texts have where a file does not say, 50 thousandths of an inch. */
internal val PLAIN_TEXT = TextFormat(Point(50 * MIL, 50 * MIL))

private const val SMALLEST_TEXT = 10
private const val LARGEST_TEXT = 2_500_000

/** Reads how [plain] is written, and whether the file says it shows. Files that wrote bold text thicker are undone. */
internal fun KicadReader.schematicEffects(plain: StyledText, areOverbarsOld: Boolean = false): Pair<StyledText, Boolean?> {
    val text = if (areOverbarsOld && version < Versions.BRACED_OVERBARS) withBracedOverbars(plain.text) else plain.text
    val (read, isVisible) = effects(plain.copy(text = text), boldIsWider = version < Versions.BOLD_IS_WIDER)
    val size = read.format.size
    val limited = Point(size.x.coerceIn(SMALLEST_TEXT, LARGEST_TEXT), size.y.coerceIn(SMALLEST_TEXT, LARGEST_TEXT))
    return read.copy(format = read.format.copy(size = limited, isMirrored = false)) to isVisible
}

/** Reads a text for which older files wrote `~` where it was empty. */
internal fun KicadReader.tildeText(): String = text().let { if (it == "~" && version < Versions.TILDE_IS_TEXT) "" else it }

/** What a field belongs to, which says what the names of fields mean. */
internal enum class FieldOwner(val kinds: List<FieldKind>) {
    LIBRARY_SYMBOL(FieldKind.OF_SYMBOLS),
    SYMBOL(FieldKind.OF_SYMBOLS),
    SHEET(listOf(FieldKind.SHEET_NAME, FieldKind.SHEET_FILE)),
    GLOBAL_LABEL(listOf(FieldKind.INTERSHEET_REFERENCES)),
    LABEL(emptyList()),
}

private val OLD_NAMES = mapOf(
    FieldOwner.SHEET to mapOf("sheet name" to FieldKind.SHEET_NAME, "sheet file" to FieldKind.SHEET_FILE),
    FieldOwner.GLOBAL_LABEL to mapOf("intersheet references" to FieldKind.INTERSHEET_REFERENCES),
)

/**
 * Reads a field of [owner], which has the fields [taken]. A second field of a fixed name is one of the user's and gets a name of its
 * own, but for that of a global label, where the last counts.
 */
internal fun KicadReader.field(owner: FieldOwner, taken: List<Field>): Field {
    var field = emptyField(owner, taken)
    val properties = mutableMapOf<String, String>()
    val isInLibrary = owner == FieldOwner.LIBRARY_SYMBOL
    lists {
        field = when (it) {
            Word.ID -> field.also {
                int()
                close()
            }
            Word.AT -> {
                val at = point()
                val format = field.content.format.copy(angle = onlyAngle())
                field.copy(at = if (isInLibrary) Point(at.x, -at.y) else at, content = field.content.copy(format = format))
            }
            Word.HIDE -> field.copy(isVisible = !onlyFlag())
            Word.EFFECTS -> {
                val (content, isVisible) = schematicEffects(field.content, areOverbarsOld = field.kind == FieldKind.VALUE)
                field.copy(content = content, isVisible = isVisible ?: field.isVisible)
            }
            Word.SHOW_NAME -> field.copy(isNameShown = flagOrBare())
            Word.DO_NOT_AUTOPLACE -> field.copy(canAutoplace = !flagOrBare())
            Word.CUSTOM_PROPERTY -> field.also { property(properties) }
            else -> unexpected()
        }
    }
    return if (properties.isEmpty()) field else field.copy(properties = properties)
}

/** Reads the name and the text of a field. */
private fun KicadReader.emptyField(owner: FieldOwner, taken: List<Field>): Field {
    next()
    val isPrivate = word == Word.PRIVATE
    if (isPrivate) next()
    val given = currentName()
    if (given.isEmpty()) fail("a field without a name")
    val isOnLabel = owner == FieldOwner.LABEL || owner == FieldOwner.GLOBAL_LABEL
    val name = if (isOnLabel && given in NET_CLASS_NAMES) NET_CLASS_NAME else given
    val named = kindOf(owner, name)
    val isTaken = owner != FieldOwner.GLOBAL_LABEL && named != null && taken.any { it.kind == named }
    val text = StyledText(tildeText(), PLAIN_TEXT)
    if (named == null || isTaken) return Field(FieldKind.USER, freeName(name, taken, isTaken), text, isPrivate = isPrivate)
    return Field(named, named.fixedName ?: freeName(name, taken, isTaken), text.copy(text = text.text.trim { it <= ' ' }))
}

private fun kindOf(owner: FieldOwner, name: String): FieldKind? = owner.kinds.find { it.fixedName.equals(name, ignoreCase = true) }
    ?: OLD_NAMES[owner]?.get(name.lowercase())
    ?: FieldKind.REFERENCE_SUFFIX.takeIf { owner == FieldOwner.SHEET && name == it.fixedName }

/** [name], or where a field has it already or it [isTaken] in other letters, the first of `name_1`, `name_2` and so on that is free. */
private fun freeName(name: String, taken: List<Field>, isTaken: Boolean): String {
    val names = taken.mapTo(HashSet()) { it.name }
    return if (!isTaken && name !in names) name else generateSequence(1) { it + 1 }.map { "${name}_$it" }.first { it !in names }
}

internal fun SyntaxWriter.field(field: Field): Unit = list("property") {
    if (field.isPrivate) word("private")
    string(field.name)
    string(field.text)
    list("at") {
        units(field.at.x, PLACES)
        units(field.at.y, PLACES)
        tenDigits(field.content.format.angle.degrees)
    }
    if (!field.isVisible) flag("hide", true)
    flag("show_name", field.isNameShown)
    flag("do_not_autoplace", !field.canAutoplace)
    effects(field.content, PLACES)
    properties(field.properties)
}

/** Writes a field of a library symbol: it lies upside down, and says whether it shows after the rest. */
internal fun SyntaxWriter.libraryField(field: Field): Unit = list("property") {
    if (field.isPrivate) word("private")
    string(field.name)
    string(field.text)
    list("at") {
        units(field.at.x, PLACES)
        units(-field.at.y, PLACES)
        sixDigits(field.content.format.angle.degrees)
    }
    flag("show_name", field.isNameShown)
    flag("do_not_autoplace", !field.canAutoplace)
    if (!field.isVisible) flag("hide", true)
    effects(field.content, PLACES)
    properties(field.properties)
}

private const val NET_CLASS_NAME = "Netclass"

/** This field of a label, with the English name where it is the one for a net class. */
internal fun Field.withPlainName(): Field = if (name in NET_CLASS_NAMES) copy(name = NET_CLASS_NAME) else this

/** What the field for a net class is called in files saved by KiCad in other languages. */
private val NET_CLASS_NAMES = setOf(
    NET_CLASS_NAME,
    "Net Class",
    "صنف الشبكة",
    "Верига Клас",
    "Classe de xarxa",
    "Třídy spojů",
    "Netklasse",
    "Netzklasse",
    "Κλάση Δικτύου",
    "Clase de red",
    "Ühendusniidiklass",
    "Verkkoluokka",
    "Classe d'Equipot",
    "מחלקת רשת",
    "नेट क्लास",
    "Hálózatosztály",
    "Kelas Net",
    "ネットクラス",
    "ქსელის კლასი",
    "네트 클래스",
    "Grandinių klasė",
    "Tīklu klase",
    "Nettklasse",
    "Klasy sieci",
    "Classes da rede",
    "Classe de Rede",
    "Класс цепей",
    "Triedy spojov",
    "Razred vozlišča",
    "Класа везе",
    "Nätklass",
    "நிகர வகுப்பு",
    "నెట్ క్లాస్",
    "เน็ตคลาส",
    "Ağ Sınıfı",
    "Клас зв'язків",
    "Lớp mạng",
    "网络类",
    "網路類",
)
