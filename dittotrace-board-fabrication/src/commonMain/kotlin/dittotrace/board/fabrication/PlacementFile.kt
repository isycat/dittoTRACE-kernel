package dittotrace.board.fabrication

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.rules.BoardFacts
import dittotrace.board.view.FootprintItem
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.geometry.cos
import dittotrace.geometry.normalized180
import dittotrace.geometry.sin
import dittotrace.model.compareNatural
import dittotrace.model.unescaped
import dittotrace.syntax.formatPlaces

/** Which parts a placement file lists. */
data class PlacementChoice(
    val hasFront: Boolean = true,
    val hasBack: Boolean = true,
    val onlySurface: Boolean = false,
    /** Whether parts with a hole through the board are left out. */
    val withoutHoles: Boolean = false,
    val withoutUnfitted: Boolean = true,
    /** Whether parts that are not in the parts list are left out. */
    val withoutUnlisted: Boolean = false,
)

/** How a placement file is made. */
data class PlacementOptions(
    val choice: PlacementChoice = PlacementChoice(),
    /** Whether the file is a table with commas, and not a text in columns. */
    val isTable: Boolean = true,
    val isMetric: Boolean = true,
    val start: StartPoint = StartPoint.SHEET,
    /** Whether places on the back are as seen from there. */
    val isBackSeenFromBehind: Boolean = false,
    /** Whether parts on the back are turned as seen from there, while their places are still as seen from the front. */
    val isBackTurnedFromBehind: Boolean = isBackSeenFromBehind,
    /** Whether a part is at the middle of the pads it is soldered to, and not where its footprint counts from. */
    val isAtMiddleOfPads: Boolean = false,
    val layout: PlacementLayout = PlacementLayout.USUAL,
    /** Of these the first that suits a part is used, but before all others one for its number. */
    val corrections: List<PlacementCorrection> = emptyList(),
    /** The fields that can have the number of a part. */
    val numberFields: List<String> = emptyList(),
)

/** A part and where it goes. */
internal class PlacedPart(facts: BoardFacts, val item: FootprintItem) {
    val footprint: Footprint = item.item.inVariant(facts.variant)
    val reference: String = facts.view.texts.shown(footprint.reference, footprint.layer, footprint)
    val value: String = unescaped(footprint.value)
}

/** The parts of a board that are placed by a machine and that [choice] wants. */
internal fun placedParts(facts: BoardFacts, choice: PlacementChoice): List<PlacedPart> {
    val parts = ArrayList<PlacedPart>()
    facts.view.forEach { if (it is FootprintItem) parts += PlacedPart(facts, it) }
    return parts.filter { part ->
        val footprint = part.footprint
        val isUnwanted = (if (footprint.isOnBack) !choice.hasBack else !choice.hasFront) ||
            Footprint.Attribute.NOT_IN_POSITION_FILES in footprint ||
            (choice.onlySurface && footprint.mounting != Footprint.Mounting.SURFACE) ||
            (choice.withoutHoles && footprint.pads.any { it.kind == Pad.Kind.PLATED_HOLE || it.kind == Pad.Kind.HOLE }) ||
            (choice.withoutUnfitted && Footprint.Attribute.NOT_FITTED in footprint) ||
            (choice.withoutUnlisted && Footprint.Attribute.NOT_IN_BOM in footprint)
        !isUnwanted
    }
}

/** The references of the parts that [choice] wants placed. A reference that several parts have is there for each of them. */
fun placedReferences(facts: BoardFacts, choice: PlacementChoice): List<String> = placedParts(facts, choice).map { it.reference }

/** The file that tells a placing machine where each part goes and how it is turned. */
fun placementFile(facts: BoardFacts, options: PlacementOptions, stamp: ExportStamp): ExportedFile {
    val choice = options.choice
    val side = if (choice.hasFront && choice.hasBack) {
        "all"
    } else if (choice.hasBack) {
        BACK
    } else {
        FRONT
    }
    val origin = options.start.on(facts.board)
    val parts = placedParts(facts, choice).map { PlacementLine(it, origin, options) }
        .sortedWith(compareBy<PlacementLine> { it.side }.thenComparator { a, b -> compareNatural(a.reference, b.reference) })
    val name = facts.view.texts.project.name + "-" + side
    if (options.isTable) return ExportedFile("$name-pos.csv", table(parts, options.layout))
    return ExportedFile("$name.pos", columns(parts, if (side == "all") "All" else side, options, stamp))
}

private const val FRONT = "top"
private const val BACK = "bottom"
private const val PLACES = 6

/** What a placement file says of one part. */
private class PlacementLine(part: PlacedPart, origin: Point, options: PlacementOptions) {
    val reference = part.reference.inOneLine()
    val value = part.value.inOneLine()
    val source = part.footprint.source.name
    val side = if (part.footprint.isOnBack) BACK else FRONT
    val x: Double
    val y: Double
    val angle: Double

    init {
        val unit = if (options.isMetric) MILLIMETRE else INCH
        val footprint = part.footprint
        val pads = if (options.isAtMiddleOfPads) part.solderedBox() else Box.EMPTY
        val at = (if (pads.isEmpty) footprint.at else pads.center) - origin
        val turn = footprint.transform.rotation
        // As seen from the side the part is on, so that what is right there is left from the front.
        val ownTurn = if (footprint.isOnBack) Angle.HALF - turn else turn
        val correction = options.correctionFor(footprint)
        val shift = correction?.shift(ownTurn, footprint.isOnBack, unit / MILLIMETRE) ?: RealPoint(0.0, 0.0)
        val across = at.x * unit + shift.x
        x = if (footprint.isOnBack && options.isBackSeenFromBehind) -across else across
        y = -at.y * unit + shift.y
        val more = Angle(correction?.turn ?: 0.0)
        val shown = if (footprint.isOnBack && !options.isBackTurnedFromBehind) turn - more else ownTurn + more
        angle = shown.normalized180().degrees
    }

    /** By how much a correction moves a part that is turned by [turn], in units of which a millimetre has [scale]; upwards is positive. */
    private fun PlacementCorrection.shift(turn: Angle, isOnBack: Boolean, scale: Double): RealPoint {
        val sideways = right * turn.cos() - up * turn.sin()
        return RealPoint(if (isOnBack) -sideways else sideways, right * turn.sin() + up * turn.cos()) * scale
    }

    /** The box around the pads with copper. Bare holes can be for something else, as those for a switch in the footprint of its socket. */
    private fun PlacedPart.solderedBox() = item.form.placed.pads
        .filter { placed -> placed.pad.kind != Pad.Kind.HOLE && placed.pad.layers.copper.isNotEmpty() }
        .fold(Box.EMPTY) { box, pad -> box.merged(pad.box) }

    private fun String.inOneLine() = replace("\r\n", " ").map { if (it in "\r\n\t") ' ' else it }.joinToString("")

    private companion object {
        const val MILLIMETRE = 1 / 1e6
        const val INCH = 0.001 / 25_400
    }
}

private fun PlacementOptions.correctionFor(footprint: Footprint): PlacementCorrection? {
    val number = numberFields.firstNotNullOfOrNull { name -> footprint.field(name)?.value?.trim()?.ifEmpty { null } }.orEmpty()
    val suiting = corrections.filter { it.suits(footprint, number) }
    return suiting.find { it.isForNumber } ?: suiting.firstOrNull()
}

private fun table(parts: List<PlacementLine>, layout: PlacementLayout) = buildString {
    fun quoted(text: String) = "\"" + text.replace("\"", "\"\"") + "\""
    append(layout.columns.joinToString(",") { it.second }).append('\n')
    for (part in parts) {
        val cells = layout.columns.map { (column, _) ->
            when (column) {
                PlacementColumn.REFERENCE -> quoted(part.reference)
                PlacementColumn.VALUE -> quoted(part.value)
                PlacementColumn.PACKAGE -> quoted(part.source)
                PlacementColumn.X -> formatPlaces(part.x, PLACES)
                PlacementColumn.Y -> formatPlaces(part.y, PLACES)
                PlacementColumn.TURN -> formatPlaces(part.angle, PLACES)
                PlacementColumn.SIDE -> if (part.side == BACK) layout.back else layout.front
            }
        }
        append(cells.joinToString(",")).append('\n')
    }
}

private fun columns(parts: List<PlacementLine>, side: String, options: PlacementOptions, stamp: ExportStamp) = buildString {
    val texts = listOf("# Ref" to PlacementLine::reference, "Val" to PlacementLine::value, "Package" to PlacementLine::source)
    val leastWidths = listOf(8, 8, 16)
    val widths = texts.zip(leastWidths) { (_, text), least -> maxOf(least, parts.maxOfOrNull { text(it).length } ?: 0) }
    append("### Footprint positions - created on ${stamp.time} ###\n")
    append("### Printed by ${stamp.application} version ${stamp.version}\n")
    append("## Unit = ${if (options.isMetric) "mm" else "inches"}, Angle = deg.\n## Side : $side\n")
    texts.zip(widths) { (title, _), width -> append(title.padEnd(width)).append("  ") }
    append("     PosX       PosY       Rot  Side\n")
    for (part in parts) {
        texts.zip(widths) { (_, text), width -> append(text(part).replace(' ', '_').padEnd(width)).append("  ") }
        append(column(part.x, width = 9)).append("  ")
        append(column(part.y, width = 9)).append("  ")
        append(column(part.angle, width = 8)).append("  ").append(part.side).append('\n')
    }
    append("## End\n")
}

private fun column(value: Double, width: Int) = formatPlaces(value, places = 4).padStart(width)
