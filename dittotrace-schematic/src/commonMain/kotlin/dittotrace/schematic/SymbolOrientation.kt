package dittotrace.schematic

import dittotrace.geometry.Point

/**
 * The eight ways a symbol can lie: a turn by [quarters] of a right angle anticlockwise, then a mirroring. Each has one
 * name here, so a symbol upside down and mirrored left to right is [MIRROR_X].
 */
enum class SymbolOrientation(private val xx: Int, private val xy: Int, private val yx: Int, private val yy: Int) {
    TURN_0(1, 0, 0, 1),
    TURN_90(0, 1, -1, 0),
    TURN_180(-1, 0, 0, -1),
    TURN_270(0, -1, 1, 0),

    /** Mirrored about the x axis, so that up becomes down. */
    MIRROR_X(1, 0, 0, -1),
    MIRROR_X_90(0, 1, 1, 0),
    MIRROR_X_270(0, -1, -1, 0),

    /** Mirrored about the y axis, so that left becomes right. */
    MIRROR_Y(-1, 0, 0, 1),
    ;

    val quarters: Int get() = when (this) {
        TURN_0, MIRROR_X, MIRROR_Y -> 0
        TURN_90, MIRROR_X_90 -> 1
        TURN_180 -> 2
        TURN_270, MIRROR_X_270 -> 3
    }

    val isMirrored: Boolean get() = this >= MIRROR_X

    /** Whether the mirroring is the one that swaps left and right. */
    val isMirroredSideways: Boolean get() = this == MIRROR_Y

    /** Whether the sides of the symbol change places with its top and bottom. */
    val isSideways: Boolean get() = xx == 0

    /** Where a point of the symbol in the library lies about the place of the symbol. */
    fun apply(p: Point): Point = Point(xx * p.x + xy * p.y, yx * p.x + yy * p.y)

    /** The place in the symbol in the library of a point about the place of the symbol. */
    fun undo(p: Point): Point = Point(xx * p.x + yx * p.y, xy * p.x + yy * p.y)

    /** This orientation, and then [next] on top of it. */
    operator fun plus(next: SymbolOrientation): SymbolOrientation = of(
        next.xx * xx + next.xy * yx,
        next.xx * xy + next.xy * yy,
        next.yx * xx + next.yy * yx,
        next.yx * xy + next.yy * yy,
    )

    companion object {
        private fun of(xx: Int, xy: Int, yx: Int, yy: Int) =
            entries.first { it.xx == xx && it.xy == xy && it.yx == yx && it.yy == yy }

        fun ofQuarters(quarters: Int): SymbolOrientation = entries[quarters.mod(TURNS)]

        private const val TURNS = 4
    }
}
