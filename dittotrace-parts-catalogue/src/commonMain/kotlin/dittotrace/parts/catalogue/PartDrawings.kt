package dittotrace.parts.catalogue

import dittotrace.library.search.LibraryEntry
import dittotrace.library.search.LibraryIndex
import dittotrace.model.LibraryId

/** How sure it is that something from a library is for a part. */
enum class Certainty {
    /** The library names this very part. */
    NAMED,

    /** The name fits, as `LM358` does for LM358DR. The pins have to be looked at. */
    LIKELY,

    /** It is the usual one for all parts of that kind, as for resistors. */
    USUAL,
}

/** A symbol and a footprint for a part. Null is what no library at hand has. */
data class PartDrawings(val symbol: LibraryEntry?, val footprint: LibraryEntry?, val certainty: Certainty?)

/**
 * Finds what libraries have for a part of a catalogue. No supplier may be asked here for drawings, so what no library has must be drawn or
 * brought by the user.
 */
class DrawingFinder(private val index: LibraryIndex) {
    private val symbols = index.entries.filter { it.kind == LibraryEntry.Kind.SYMBOL }
    private val footprints = index.entries.filter { it.kind == LibraryEntry.Kind.FOOTPRINT }
    private val byText = HashMap<String, LibraryEntry>().apply {
        for (symbol in symbols) for (text in symbol.fields.values) getOrPut(text.trim().uppercase()) { symbol }
    }

    /** Symbols by the first letters of their names, for those of families. */
    private val byStart = symbols.filter { it.id.name.length >= LEAST_NAME }.groupBy { it.id.name.take(LEAST_NAME).uppercase() }

    fun find(part: CataloguePart): PartDrawings {
        val named = listOf(part.number, part.makerNumber).filter { it.isNotEmpty() }.firstNotNullOfOrNull { byText[it.uppercase()] }
        val (symbol, certainty) = when {
            named != null -> named to Certainty.NAMED
            else -> family(part)?.let {
                it to
                    if (it.id.name.equals(part.makerNumber, ignoreCase = true)) Certainty.NAMED else Certainty.LIKELY
            }
                ?: usual(part)?.let { it to Certainty.USUAL } ?: (null to null)
        }
        val footprint = symbol?.let { footprintFor(it, part) } ?: footprintFor(part)
        return PartDrawings(symbol, footprint, certainty)
    }

    /** The symbol whose name says the most of the number of the part. An `x` in a name stands for any letter, as in STM32G030F6Px. */
    private fun family(part: CataloguePart): LibraryEntry? {
        val number = part.makerNumber
        if (number.length < LEAST_NAME) return null
        return byStart[number.take(LEAST_NAME).uppercase()].orEmpty().filter { begins(number, it.id.name) }
            .maxWithOrNull(compareBy({ it.id.name.count { c -> c != 'x' } }, { it.footprint != null }))
    }

    private fun begins(number: String, name: String): Boolean {
        if (name.length > number.length) return false
        val fits = name.indices.all { name[it] == 'x' || name[it].equals(number[it], ignoreCase = true) }
        // LM3 is no family of LM358: after its digits a name has to end where those of the number end.
        val next = number.getOrNull(name.length)
        return fits && !(name.last().isDigit() && next?.isDigit() == true)
    }

    private fun usual(part: CataloguePart): LibraryEntry? {
        val kind = part.category.lowercase()
        val name = USUAL.firstOrNull { (words, _) -> words.all { it in kind } }?.second ?: return null
        return symbols.find { it.id.name == name && it.id.library == "Device" } ?: symbols.find { it.id.name == name }
    }

    private fun footprintFor(symbol: LibraryEntry, part: CataloguePart): LibraryEntry? {
        val own = footprints.find { it.id == symbol.footprint }
        val suiting = listOfNotNull(own) + index.footprintsFor(symbol)
        val same = suiting.firstOrNull { it.suits(part) }
        // The one that a symbol comes with is for its part, unless the case is known to be another.
        return same ?: own?.takeIf { part.case.isEmpty() || !it.isKnownNotToSuit(part) }
    }

    private fun footprintFor(part: CataloguePart): LibraryEntry? =
        if (part.case.isEmpty() || PartCase.chip(part.case) != null) null else footprints.find { it.suits(part) }

    private fun LibraryEntry.suits(part: CataloguePart) = PartCase.compare(id, part.case) == PartCase.Likeness.SAME && !hasOtherPins(part)

    private fun LibraryEntry.isKnownNotToSuit(part: CataloguePart) =
        PartCase.compare(id, part.case) == PartCase.Likeness.DIFFERENT || hasOtherPins(part)

    private fun LibraryEntry.hasOtherPins(part: CataloguePart) = part.pins != null && part.pins != 0 && pins < part.pins

    private companion object {
        const val LEAST_NAME = 4

        val USUAL = listOf(
            listOf("resistor", "network") to null, listOf("resistor", "array") to null, listOf("potentiometer") to null,
            listOf("thermistor") to null,
            listOf("varistor") to null, listOf("photo") to null, listOf("resistor") to "R",
            listOf("electrolytic") to "C_Polarized", listOf("tantalum") to "C_Polarized", listOf("capacitor") to "C",
            listOf("ferrite") to "FerriteBead", listOf("inductor") to "L",
        )
    }
}
