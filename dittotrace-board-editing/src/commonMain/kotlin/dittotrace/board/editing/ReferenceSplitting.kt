package dittotrace.board.editing

import dittotrace.board.Footprint
import dittotrace.model.Uuid
import dittotrace.model.UuidPath

/** What the references on a sheet that is used more than once end in. The sheet with the lowest [rank] comes first. */
data class SheetSuffix(val rank: Int, val suffix: String)

/** The reference of a footprint without the [suffix] of its sheet. */
internal class ReferenceSplit(
    val base: String,
    val suffix: String,
    /** Which of the copies on such sheets has the number that they share. */
    val leader: Uuid,
    val isShared: Boolean,
    /** Whether the end of the reference does not fit its sheet, so that its number can not be told. */
    val isUnclear: Boolean,
)

/** The references of [footprints] by the id of each. The [suffixes] are those of sheets, null where they are not known but in use. */
internal fun splitReferences(footprints: List<Footprint>, suffixes: Map<UuidPath, SheetSuffix>?): Map<Uuid, ReferenceSplit> {
    val sheets = footprints.associate { it.id to suffixes?.sheetOf(it) }
    val bases = footprints.associate { it.id to baseOf(it, sheets[it.id]?.suffix.orEmpty(), suffixes != null) }

    fun family(footprint: Footprint): Pair<Uuid, String>? {
        val base = bases[footprint.id]?.takeIf { sheets[footprint.id] != null && it.any(Char::isDecimal) } ?: return null
        return footprint.origin.path.steps.last() to base
    }

    val families = footprints.groupBy(::family)
    return footprints.associate { footprint ->
        val base = bases.getValue(footprint.id)
        val family = family(footprint)?.let(families::getValue).orEmpty()
        val isShared = family.any { !sheets[it.id]?.suffix.isNullOrEmpty() }
        val leader = if (isShared) family.minBy { sheets.getValue(it.id)?.rank ?: 0 } else footprint
        val suffix = if (family.isEmpty()) "" else sheets[footprint.id]?.suffix.orEmpty()
        footprint.id to ReferenceSplit(base ?: footprint.reference, suffix, leader.id, isShared, base == null)
    }
}

/** What stands for the sheet of [footprint]: its own path for a sheet that is a part itself, or else that of the sheet it is on. */
private fun Map<UuidPath, SheetSuffix>.sheetOf(footprint: Footprint): SheetSuffix? {
    val steps = footprint.origin.path.steps
    return if (steps.isEmpty()) null else get(footprint.origin.path) ?: get(UuidPath(steps.dropLast(1)))
}

/** The reference without [suffix], or null where it does not fit. */
private fun baseOf(footprint: Footprint, suffix: String, isKnown: Boolean): String? {
    val reference = footprint.reference
    val base = reference.removeSuffix(suffix)
    val isWhole = suffix.isEmpty() || (base.isNotEmpty() && base != reference)
    val hasPlainNumber = base.dropWhile { !it.isDecimal() }.all(Char::isDecimal)
    return base.takeIf { isWhole && hasPlainNumber && (isKnown || footprint.origin.path.steps.size < 2) }
}

internal fun Char.isDecimal(): Boolean = this in '0'..'9'
