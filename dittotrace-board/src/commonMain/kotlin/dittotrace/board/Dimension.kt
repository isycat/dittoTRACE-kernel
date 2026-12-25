package dittotrace.board

import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid

/** A length written on the board, or a note with an arrow. */
data class Dimension(
    override val id: Uuid,
    val kind: Kind,
    val start: Point,
    val end: Point,
    val text: BoardText,
    val value: ValueStyle = ValueStyle(),
    val lines: LineStyle = LineStyle(),
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LayerItem,
    BoardDrawing {
    override val layer: Layer get() = text.layer

    sealed interface Kind

    /** Kinds whose line is parallel to what they measure, [height] away from it. */
    sealed interface Straight : Kind {
        val height: Int
        val extensionHeight: Int
        val arrowsPointOut: Boolean
    }

    data class Aligned(
        override val height: Int = 0,
        override val extensionHeight: Int = DEFAULT_EXTENSION,
        override val arrowsPointOut: Boolean = true,
    ) : Straight

    /** Measures only along one axis of the board. */
    data class Orthogonal(
        override val height: Int = 0,
        val isVertical: Boolean = false,
        override val extensionHeight: Int = DEFAULT_EXTENSION,
        override val arrowsPointOut: Boolean = true,
    ) : Straight

    /** The radius of an arc, its line going on for [leaderLength] after the arc. */
    data class Radial(val leaderLength: Int = 3_810_000) : Kind

    /** A text with an arrow to what it is about. */
    data class Leader(val frame: Frame = Frame.NONE) : Kind {
        enum class Frame { NONE, RECTANGLE, CIRCLE, ROUNDED_RECTANGLE }
    }

    /** A cross at a centre. */
    data object Center : Kind

    /** How the measured value becomes a text. */
    data class ValueStyle(
        val prefix: String = "",
        val suffix: String = "",
        val unit: Unit = Unit.AUTOMATIC,
        val unitStyle: UnitStyle = UnitStyle.BARE,
        val precision: Precision = Precision.X_XXXX,
        /** What is written instead of the value. */
        val override: String? = null,
        val dropsZeros: Boolean = false,
    )

    enum class Unit { INCH, MIL, MILLIMETRE, AUTOMATIC }

    enum class UnitStyle { NONE, BARE, IN_BRACKETS }

    /** How many decimal places a value has: those of an `X` always, those of a `V` as they suit inches, by the unit. */
    enum class Precision(val places: Int, val dependsOnUnit: Boolean = false) {
        X(0),
        X_X(1),
        X_XX(2),
        X_XXX(places = 3),
        X_XXXX(places = 4),
        X_XXXXX(places = 5),
        V_VV(2, true),
        V_VVV(places = 3, true),
        V_VVVV(places = 4, true),
        V_VVVVV(places = 5, true),
    }

    enum class TextPlace { OUTSIDE, IN_LINE, FREE }

    data class LineStyle(
        val width: Int = 200_000,
        val arrowLength: Int = 1_270_000,
        val extensionOffset: Int = 0,
        val textPlace: TextPlace = TextPlace.OUTSIDE,
        val keepsTextAligned: Boolean = true,
    )

    companion object {
        /** How far the arrows of the usual length reach to the side. */
        const val DEFAULT_EXTENSION: Int = 586_420
    }
}
