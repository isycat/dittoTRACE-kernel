package dittotrace.board.rules

import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid

/** A fault that a project knows of and accepts. */
data class Exclusion(
    val check: BoardCheck,
    val at: Point,
    val items: List<Uuid>,

    /** The layer, for the checks that can find a fault at one place on several. */
    val layer: Layer = Layer.UNDEFINED,
    val comment: String = "",
) {
    /** Whether this is about the same fault as [other], whatever is said of it. */
    fun isSameFault(other: Exclusion): Boolean = check == other.check && at == other.at && items.toSet() == other.items.toSet() &&
        (check == BoardCheck.UNCONNECTED || layer == other.layer)
}
