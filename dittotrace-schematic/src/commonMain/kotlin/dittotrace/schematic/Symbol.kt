package dittotrace.schematic

import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.UuidPath

/** A pin of a placed symbol: its own id, and the use chosen for it where that is not the usual one. */
data class PlacedPin(val number: String, val id: Uuid, val alternate: String = "", val properties: Map<String, String> = emptyMap())

/** Whether a net goes on through a symbol of two pins, for what looks at chains of nets. */
enum class Passthrough { DEFAULT, BLOCK, FORCE }

/** A symbol of a library placed on a sheet. */
data class Symbol(
    override val id: Uuid,

    /** The symbol it was placed from. */
    val source: LibraryId,

    /** The name the sheet keeps its copy of that symbol under, where that is not the name of [source]. */
    val localName: String? = null,
    val at: Point,
    val orientation: SymbolOrientation = SymbolOrientation.TURN_0,
    val unit: Int = 1,
    val bodyStyle: Int = 1,
    val attributes: Attributes = Attributes.NONE,
    val pinMap: PinMapChoice = PinMapChoice.DEFAULT,
    val passthrough: Passthrough = Passthrough.DEFAULT,
    val areFieldsAutoplaced: Boolean = false,

    /** Those of fixed names first. */
    val fields: List<Field> = emptyList(),
    val pins: List<PlacedPin> = emptyList(),
    val instances: List<SymbolInstance> = emptyList(),
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem {
    /** The name of the copy of its library symbol that the sheet keeps. */
    val libraryName: String get() = localName ?: source.toString()

    fun field(kind: FieldKind): Field? = fields.find(kind)

    fun instance(path: UuidPath): SymbolInstance? = instances.find { it.path == path }

    /** Where a point of the library symbol is on the sheet. */
    fun placed(p: Point): Point = at + orientation.apply(p)
}

/**
 * The pins that a symbol drawn from [library] has in its body style, of all units, each with the placed pin of its number. Where
 * the library symbol has pins that the placed one lacks, these take the ids left over, and after them those of [newId].
 */
fun Symbol.pinsOf(library: LibrarySymbol, newId: (Int) -> Uuid): List<Pair<LibraryPin, PlacedPin>> {
    val byNumber = HashMap<String, ArrayDeque<PlacedPin>>()
    for (pin in pins) byNumber.getOrPut(pin.number) { ArrayDeque() } += pin
    val drawn = library.pins.filter { it.bodyStyle == 0 || it.bodyStyle == bodyStyle }
    val matched = drawn.map { byNumber[it.number]?.removeFirstOrNull() }
    val taken = matched.mapNotNullTo(HashSet()) { it?.id }
    val left = pins.filterTo(ArrayDeque()) { it.id !in taken }
    var made = 0
    return drawn.mapIndexed { i, pin ->
        pin to (matched[i] ?: left.removeFirstOrNull()?.copy(number = pin.number) ?: PlacedPin(pin.number, newId(made++)))
    }
}
