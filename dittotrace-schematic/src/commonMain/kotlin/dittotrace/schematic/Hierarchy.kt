package dittotrace.schematic

import dittotrace.expressions.Evaluator
import dittotrace.expressions.Surroundings
import dittotrace.expressions.TextUse
import dittotrace.expressions.VariableSource
import dittotrace.expressions.VariableText
import dittotrace.model.UuidPath
import dittotrace.model.compareNatural
import dittotrace.model.unescaped

/**
 * A sheet where it is shown. A file that many sheets show has a place for each, and is another part of the design in each.
 * [path] leads here from the top; [file] is null where the sheet would show one of the sheets it is on.
 */
class SheetPlace internal constructor(
    val top: TopSheet,
    val parent: SheetPlace?,
    val sheet: Sheet?,
    val path: UuidPath,
    val file: String?,
) {
    /** The number of the page, as its author gave it. */
    val page: String get() = if (parent == null || sheet == null) top.page else sheet.instance(parent.path)?.page.orEmpty()

    /** Where the page stands among the others, from one on. */
    var number: Int = 0
        internal set

    val name: String get() = sheet?.name ?: top.name

    /** The sheets that this one is on, from itself up. */
    val upward: Sequence<SheetPlace> get() = generateSequence(this) { it.parent }

    /** What references on this sheet end in, put together from the suffixes of the sheets down to it. */
    val referenceSuffix: String = parent?.referenceSuffix.orEmpty() + sheet?.let(::ownSuffix).orEmpty()

    private fun ownSuffix(sheet: Sheet): String {
        val text = sheet.fields.find(FieldKind.REFERENCE_SUFFIX)?.text.orEmpty()
        if (text.isEmpty()) return ""
        val texts = plainTexts { name ->
            upward.firstNotNullOfOrNull { place ->
                place.sheet?.fields?.find { it.kind == FieldKind.USER && it.name == name }
            }?.text?.let(::unescaped)
        }
        return VariableText.withoutMarks(texts.resolved(unescaped(text), TextUse.CHECKED))
    }

    fun isWithin(other: SheetPlace): Boolean = path.startsWith(other.path)

    override fun toString(): String = path.toString()
}

/** All the sheets of a schematic in their places, in the order of their pages. */
class Hierarchy private constructor(
    val places: List<SheetPlace>,
    /** The places in the order they are found going down from the top. */
    val downward: List<SheetPlace>,
) {
    private val byPath = places.associateBy { it.path }
    private val byFile = places.filter { it.file != null }.groupBy { it.file }

    /** Sheets that would show themselves, so that nothing is below them. */
    val loops: List<SheetPlace> get() = places.filter { it.file == null }

    val hasReferenceSuffixes: Boolean = places.any { it.referenceSuffix.isNotEmpty() }

    operator fun get(path: UuidPath): SheetPlace? = byPath[path]

    fun showing(file: String): List<SheetPlace> = byFile[file].orEmpty()

    /** The place that speaks for [file] where only one can: the first by its page, and then by its path. */
    fun first(file: String): SheetPlace? =
        showing(file).minWithOrNull { a, b -> comparePages(a.page, b.page).let { if (it != 0) it else a.path.compareTo(b.path) } }

    /** The first number that no page has. */
    fun nextPage(): String = places.mapNotNullTo(HashSet()) { it.page.toLongOrNull() }.let { used ->
        generateSequence(1L) { it + 1 }.first {
            it !in
                used
        }
    }.toString()

    companion object {
        /** Numbers before other names, and those in the order a person would sort them. */
        fun comparePages(a: String, b: String): Int {
            if (a == b) return 0
            val first = a.toLongOrNull()
            val second = b.toLongOrNull()
            val order = when {
                first != null && second != null -> first.compareTo(second)
                first != null -> -1
                second != null -> 1
                else -> compareNatural(a, b)
            }
            return if (order != 0) order else a.compareTo(b)
        }

        internal fun of(schematic: Schematic): Hierarchy {
            val sheets = HashMap<String, List<Sheet>>()
            val found = mutableListOf<SheetPlace>()

            fun sheetsOf(file: String) = sheets.getOrPut(file) {
                val list = mutableListOf<Sheet>()
                schematic.files[file]?.items?.forEach { _, item -> if (item is Sheet) list += item }
                list.sortedWith(compareBy({ it.at.x }, { it.at.y }, { it.id }))
            }

            fun add(place: SheetPlace) {
                found += place
                for (sheet in sheetsOf(place.file ?: return)) {
                    val file = schematic.settings.pathOf(sheet.fileName, place.file)
                    val isLoop = place.upward.any { it.file == file }
                    add(SheetPlace(place.top, place, sheet, place.path + sheet.id, if (isLoop) null else file))
                }
            }
            for (top in schematic.tops) add(SheetPlace(top, null, null, UuidPath(listOf(top.id)), top.file))
            val pages = found.associateWith { it.page }
            val sorted = found.sortedWith { a, b -> comparePages(pages.getValue(a), pages.getValue(b)) }
            sorted.forEachIndexed { index, place -> place.number = index + 1 }
            return Hierarchy(sorted, found)
        }
    }
}

/** For texts that ask for nothing but variables: no clock, no chance, no repository. */
private object NoSurroundings : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.0
}

internal fun plainTexts(source: VariableSource): VariableText = VariableText(Evaluator(NoSurroundings), source)

internal fun plainTexts(variables: Map<String, String>): VariableText = plainTexts(variables::get)
