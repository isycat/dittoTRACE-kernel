package dittotrace.drawing

/** How a line is dashed. [DEFAULT] is as the kind of thing it draws is dashed. */
enum class LineStyle { DEFAULT, SOLID, DASH, DOT, DASH_DOT, DASH_DOT_DOT }

/** How a line is drawn. A [width] of 0 is that of the kind of thing it draws. */
data class Stroke(val width: Int = 0, val style: LineStyle = LineStyle.DEFAULT, val color: Color = Color.UNSPECIFIED) : Comparable<Stroke> {
    override fun compareTo(other: Stroke): Int = compareValuesBy(this, other, Stroke::width, Stroke::style, Stroke::color)
}

/** What the inside of a shape is drawn with. Only a [Kind] with a colour of its own uses [color]. */
data class Fill(val kind: Kind = Kind.NONE, val color: Color = Color.UNSPECIFIED) {
    enum class Kind {
        NONE,

        /** The colour of the outline. */
        OUTLINE,

        /** The colour of the background of symbols. */
        BACKGROUND,
        COLOR,
        HATCH,
        REVERSE_HATCH,
        CROSS_HATCH,
        ;

        val isHatched: Boolean get() = this >= HATCH
        val hasColor: Boolean get() = this >= COLOR
    }

    companion object {
        val NONE: Fill = Fill()
    }
}
