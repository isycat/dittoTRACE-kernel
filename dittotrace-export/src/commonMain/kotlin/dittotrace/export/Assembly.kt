package dittotrace.export

import dittotrace.board.fabrication.PlacementChoice
import dittotrace.board.fabrication.PlacementColumn
import dittotrace.board.fabrication.PlacementCorrection
import dittotrace.board.fabrication.PlacementLayout
import dittotrace.board.fabrication.PlacementOptions
import dittotrace.board.fabrication.placedReferences
import dittotrace.model.compareNatural
import dittotrace.parts.AssemblyHouse
import dittotrace.parts.PartsList

/**
 * How the placement file for this house is made. The guides of JLCPCB name its columns and count turns against the clock. That parts on
 * the back are turned as seen from there, but have their places as seen from the front, its guides do not say; two plug-ins of KiCad
 * that many order with do it so.
 */
fun AssemblyHouse.placement(corrections: List<PlacementCorrection> = emptyList()): PlacementOptions = PlacementOptions(
    PlacementChoice(withoutUnlisted = true),
    isBackTurnedFromBehind = this == AssemblyHouse.JLCPCB,
    isAtMiddleOfPads = this == AssemblyHouse.JLCPCB,
    layout = LAYOUT,
    corrections = corrections,
    numberFields = numberFields,
)

private val LAYOUT = PlacementLayout(
    listOf(
        PlacementColumn.REFERENCE to "Designator",
        PlacementColumn.VALUE to "Val",
        PlacementColumn.PACKAGE to "Package",
        PlacementColumn.X to "Mid X",
        PlacementColumn.Y to "Mid Y",
        PlacementColumn.TURN to "Rotation",
        PlacementColumn.SIDE to "Layer",
    ),
)

/** Something that keeps an assembly house from fitting the parts with these [references], or makes it ask. */
data class AssemblyProblem(val kind: Kind, val references: List<String>) {
    enum class Kind {
        /** The parts are to be placed, but have no number to order them by. */
        NO_NUMBER,

        /** What stands as their number does not look like one of this house. */
        STRANGE_NUMBER,

        /** They are in the parts list, but not placed, as holes for screws and what is fitted by hand. The parts list should leave them out. */
        NOT_PLACED,

        /** They have a place on the board, but are not in the parts list. */
        NOT_LISTED,

        /** Several parts on the board have this reference. */
        TWICE,

        /** These references differ only in capitals, which the house does not tell apart. */
        ONLY_CAPITALS_DIFFER,
    }
}

/** What stands in the way of having [house] fit the parts of this design, problem by problem. Empty where nothing does or there is no schematic. */
fun ExportSource.assemblyProblems(house: AssemblyHouse): List<AssemblyProblem> {
    val list = PartsList(parts ?: return emptyList(), house.parts)
    val listed = list.lines.flatMap { it.references }
    val placed = placedReferences(board.facts, house.placement().choice)
    val onBoard = placed.toSet()
    val numbers = list.lines.map { it to it.text(house.numberField).trim() }
    val pattern = house.numberPattern
    val strange = numbers.filter { (_, number) -> number.isNotEmpty() && pattern?.matches(number) == false }
    val found = mapOf(
        AssemblyProblem.Kind.NO_NUMBER to
            listOf(numbers.filter { it.second.isEmpty() }.flatMap { it.first.references }.filter { it in onBoard }),
        AssemblyProblem.Kind.STRANGE_NUMBER to strange.map { it.first.references },
        AssemblyProblem.Kind.NOT_PLACED to listOf(listed - onBoard),
        AssemblyProblem.Kind.NOT_LISTED to listOf((placed - listed.toSet()).distinct()),
        AssemblyProblem.Kind.TWICE to listOf(placed.groupBy { it }.filter { it.value.size > 1 }.keys.toList()),
        AssemblyProblem.Kind.ONLY_CAPITALS_DIFFER to listed.distinct().groupBy { it.uppercase() }.values.filter { it.size > 1 },
    )
    return found.flatMap { (kind, groups) ->
        groups.filter { it.isNotEmpty() }.map { AssemblyProblem(kind, it.sortedWith { a, b -> compareNatural(a, b) }) }
    }
}
