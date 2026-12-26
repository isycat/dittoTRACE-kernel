package dittotrace.board.fabrication

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.rules.BoardFacts
import dittotrace.board.view.FootprintItem
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.normalized180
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
    /** Whether places count from the origin that the board sets for its files. */
    val isFromOrigin: Boolean = false,
    /** Whether places on the back are as seen from there. */
    val isBackSeenFromBehind: Boolean = false,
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
    val parts = placedParts(facts, choice).map { PlacementLine(it, facts, options) }
        .sortedWith(compareBy<PlacementLine> { it.side }.thenComparator { a, b -> compareNatural(a.reference, b.reference) })
    val name = facts.view.texts.project.name + "-" + side
    if (options.isTable) return ExportedFile("$name-pos.csv", table(parts))
    return ExportedFile("$name.pos", columns(parts, if (side == "all") "All" else side, options, stamp))
}

private const val FRONT = "top"
private const val BACK = "bottom"

/** What a placement file says of one part. */
private class PlacementLine(part: PlacedPart, facts: BoardFacts, options: PlacementOptions) {
    val reference = part.reference.inOneLine()
    val value = part.value.inOneLine()
    val source = part.footprint.source.name
    val side = if (part.footprint.isOnBack) BACK else FRONT
    val x: Double
    val y: Double
    val angle: Double

    init {
        val unit = if (options.isMetric) MILLIMETRE else INCH
        val at = part.footprint.at - if (options.isFromOrigin) facts.board.setup.origin else Point.ZERO
        val isMirrored = part.footprint.isOnBack && options.isBackSeenFromBehind
        val turn = part.footprint.transform.rotation
        x = (if (isMirrored) -at.x else at.x) * unit
        y = -at.y * unit
        angle = (if (isMirrored) Angle.HALF - turn else turn).normalized180().degrees
    }

    private fun String.inOneLine() = replace("\r\n", " ").map { if (it in "\r\n\t") ' ' else it }.joinToString("")

    private companion object {
        const val MILLIMETRE = 1 / 1e6
        const val INCH = 0.001 / 25_400
    }
}

private fun table(parts: List<PlacementLine>) = buildString {
    fun quoted(text: String) = "\"" + text.replace("\"", "\"\"") + "\""
    append("Ref,Val,Package,PosX,PosY,Rot,Side\n")
    for (part in parts) {
        val texts = listOf(part.reference, part.value, part.source).map(::quoted)
        val numbers = listOf(part.x, part.y, part.angle).map { formatPlaces(it, 6) }
        append((texts + numbers + part.side).joinToString(",")).append('\n')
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
