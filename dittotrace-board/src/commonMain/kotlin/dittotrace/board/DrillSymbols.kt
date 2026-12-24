package dittotrace.board

import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid

/** How far a hole may be wider or narrower than its size. */
data class Tolerance(val plus: Int, val minus: Int)

/** Which mark stands for which holes in drawings of a board. */
data class DrillSymbols(
    val name: String = "",
    val groupedBy: Set<GroupKey> = DEFAULT_KEYS,
    val policy: Policy = Policy.SHAPES_THEN_LETTERS,
    val size: Int = 1_500_000,
    val lineWidth: Int = 150_000,
    /** Whether a mark once given to a group of holes stays with it. */
    val keepsMarks: Boolean = true,
    val platedTolerance: Tolerance? = null,
    val unplatedTolerance: Tolerance? = null,
    val sizeTolerances: Map<SizeKey, Tolerance> = emptyMap(),
    /** The marks by what the holes of a group have in common. */
    val marks: Map<String, DrillMark> = emptyMap(),
) {
    /** What holes with the same mark have in common. */
    enum class GroupKey { SIZE, SLOT, PLATING, SPAN, OPERATION, HOLE_FUNCTION, PROTECTION, POST_MACHINING }

    enum class Policy { SHAPES, LETTERS, SHAPES_THEN_LETTERS, SIZE_TEXT }

    data class SizeKey(val isPlated: Boolean, val diameter: Int) : Comparable<SizeKey> {
        override fun compareTo(other: SizeKey): Int = compareValuesBy(this, other, { !it.isPlated }, { it.diameter })
    }

    fun tolerance(isPlated: Boolean, diameter: Int): Tolerance? =
        sizeTolerances[SizeKey(isPlated, diameter)] ?: if (isPlated) platedTolerance else unplatedTolerance

    private companion object {
        val DEFAULT_KEYS = GroupKey.entries.toSet() - GroupKey.HOLE_FUNCTION - GroupKey.PROTECTION
    }
}

/** The mark of a group of holes. */
data class DrillMark(val sign: Sign, val description: String = "") {
    sealed interface Sign

    data class Shape(val number: Int) : Sign

    data class Letter(val text: String) : Sign

    data object SizeText : Sign
}

/** The layers that one run of the drill goes through. */
data class DrillSpan(
    val first: Layer = Layer.FRONT_COPPER,
    val last: Layer = Layer.BACK_COPPER,
    val isBackDrill: Boolean = false,
    val isUnplated: Boolean = false,
)

/** The marks of all holes, or of those of one [span], drawn beside or on the board. */
data class DrillMap(
    override val id: Uuid,
    override val layer: Layer,
    val offset: Point = Point.ZERO,
    val markSize: Int = 1_500_000,
    val span: DrillSpan? = null,
    val outlinesSlots: Boolean = true,
    val hasGuideCross: Boolean = false,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LayerItem,
    BoardDrawing
