package dittotrace.parts.catalogue

import dittotrace.model.valueNumber
import dittotrace.parts.AssemblyHouse
import dittotrace.parts.PartsLine
import dittotrace.parts.PartsList
import dittotrace.parts.PartsSource

/** What is wrong with a line of a parts list where it is held against a catalogue. */
enum class PartDoubt {
    /** The line names no part. */
    NO_NUMBER,

    /** The catalogue does not have the number. A supplier may have it nevertheless, if the catalogue holds only some of its parts. */
    NOT_FOUND,

    /** There are fewer in stock than are needed. */
    TOO_FEW,

    /** The part does not fit the footprint. */
    OTHER_CASE,

    /** The part does not have the value that the design gives it. */
    OTHER_VALUE,
}

/** A line of a parts list with the [part] it names, how many are needed for all boards, and what is doubtful about it. */
class CheckedLine internal constructor(
    val line: PartsLine,
    /** The values that the design gives the parts, usually one. */
    val values: List<String>,
    /** The footprints that the design has for them, usually one. */
    val footprints: List<String>,
    val number: String,
    val part: CataloguePart?,
    val needed: Int,
) {
    val cost: Double? get() = part?.costOf(needed)

    val doubts: List<PartDoubt> = buildList {
        if (number.isEmpty()) {
            add(PartDoubt.NO_NUMBER)
        } else if (part == null) {
            add(PartDoubt.NOT_FOUND)
        }
        if (part == null) return@buildList
        if (!part.hasStockFor(needed)) add(PartDoubt.TOO_FEW)
        if (footprints.any { PartCase.compare(it, part.case) == PartCase.Likeness.DIFFERENT }) add(PartDoubt.OTHER_CASE)
        if (values.any { hasOtherValue(part, it) }) add(PartDoubt.OTHER_VALUE)
    }

    /** Whether [part] is a resistor, capacitor or inductor that gives values, of which none is the [value] of the design. */
    private fun hasOtherValue(part: CataloguePart, value: String): Boolean {
        val unit = UNITS[line.references.first().takeWhile(Char::isLetter)] ?: return false
        val wanted = PartWord(
            value.trim().substringBefore(' ').let {
                if (it.lastOrNull()?.isDigit() == true &&
                    valueNumber(it) != null
                ) {
                    it + unit
                } else {
                    it
                }
            },
        )
        if (wanted.value == null) return false
        val given = PartWord.all(part.description).filter { it.value != null && it.text.endsWith(unit.lowercase()) }
        return given.isNotEmpty() && given.none(wanted::isSameValueAs)
    }

    private companion object {
        val UNITS = mapOf("R" to "Ω", "C" to "F", "L" to "H")
    }
}

/** The parts of a design held against a [catalogue], as [house] would buy them for [boards] boards. */
class DesignParts(source: PartsSource, val house: AssemblyHouse, val catalogue: PartCatalogue, val boards: Int) {
    val lines: List<CheckedLine> = PartsList(source, house.parts).lines.map { line ->
        val number = line.text(house.numberField).trim()
        val part = number.ifEmpty { null }?.let(catalogue::find)
        CheckedLine(line, line.texts("Value"), line.texts("Footprint"), number, part, line.quantity * boards)
    }

    /** What all parts cost for which the catalogue has a price. Fees, freight and spare parts are not in it. */
    val cost: Double get() = lines.sumOf { it.cost ?: 0.0 }

    /** Whether [cost] is for all of the parts. */
    val isCostWhole: Boolean get() = lines.all { it.cost != null }

    /** The parts for which the house has to set up a machine for a fee. */
    val extended: List<CheckedLine> get() = lines.filter { it.part?.readiness == CataloguePart.Readiness.EXTENDED }

    /**
     * Parts that [line] could have instead of its own, or as its first: of the same value, for the same footprint, and enough of them.
     * None where the parts of the line differ in that.
     */
    fun othersFor(line: CheckedLine, most: Int = 10): List<PartFind> {
        val value = line.values.singleOrNull()?.trim().orEmpty()
        val footprint = line.footprints.singleOrNull()
        if (value.isEmpty() || value == "~" || footprint == null) return emptyList()
        val wish = PartWish(line.needed, onlyInStock = true, case = footprint)
        val words = if (value.last().isDigit() && valueNumber(value) != null &&
            line.line.references.first().startsWith('R')
        ) {
            "${value}Ω"
        } else {
            value
        }
        return catalogue.search(words, wish, most + 1).filter { it.part.number != line.part?.number }.take(most)
    }
}
