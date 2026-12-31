package dittotrace.schematic.checks

import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.model.UuidPath

/** A fault that a check found. */
data class Violation(
    val check: Check,

    /** The sheet it is shown on, and the point on it. */
    val sheet: UuidPath,
    val at: Point,

    /** What is at fault, what matters most first. */
    val items: List<Uuid>,
    val text: String,

    /** The sheets that the first items are on, where the check says so. */
    val itemSheets: List<UuidPath> = emptyList(),

    /** Whether it is about the sheet in one place, and not about its file wherever it is shown. */
    val isOfOnePlace: Boolean = true,

    /** Why it is not to be counted, where the project says that it is not. */
    val exclusion: Exclusion? = null,
) {
    val isExcluded: Boolean get() = exclusion != null

    /** What a project keeps to accept this fault. */
    fun toExclusion(comment: String = ""): Exclusion =
        Exclusion(check, at, items, sheet.takeIf { isOfOnePlace }, itemSheets, comment = comment)
}

/** A fault that a project knows of and accepts. */
data class Exclusion(
    val check: Check,
    val at: Point,
    val items: List<Uuid>,
    val sheet: UuidPath? = null,
    val itemSheets: List<UuidPath> = emptyList(),

    /** A text that the fault is about, for items that have none of their own ids. */
    val childText: String = "",
    val comment: String = "",
)
