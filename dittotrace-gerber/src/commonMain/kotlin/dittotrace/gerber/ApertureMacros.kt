package dittotrace.gerber

import dittotrace.geometry.Point

/** The shapes of apertures that a file has to define before it can use them. */
internal object ApertureMacros {
    const val ROUNDED_RECTANGLE = "RoundRect"
    const val TURNED_RECTANGLE = "RotRect"
    const val TURNED_OVAL = "HorizOval"

    fun ofCorners(count: Int) = "Outline${count}P"

    // Many readers turn a whole aperture wrongly, so this is given by its corners, and its circles and lines are not turned.
    val roundedRectangle = """
        %AMRoundRect*
        0 Rectangle with rounded corners*
        0 $1 Rounding radius*
        0 $2 $3 $4 $5 $6 $7 $8 $9 X,Y pos of 4 corners*
        0 Add a 4 corners polygon primitive as box body*
        4,1,4,$2,$3,$4,$5,$6,$7,$8,$9,$2,$3,0*
        0 Add four circle primitives for the rounded corners*
        1,1,$1+$1,$2,$3*
        1,1,$1+$1,$4,$5*
        1,1,$1+$1,$6,$7*
        1,1,$1+$1,$8,$9*
        0 Add four rect primitives between the rounded corners*
        20,1,$1+$1,$2,$3,$4,$5,0*
        20,1,$1+$1,$4,$5,$6,$7,0*
        20,1,$1+$1,$6,$7,$8,$9,0*
        20,1,$1+$1,$8,$9,$2,$3,0*%

    """.trimIndent()

    val turnedRectangle = """
        %AMRotRect*
        0 Rectangle, with rotation*
        0 The origin of the aperture is its center*
        0 $1 length*
        0 $2 width*
        0 $3 Rotation angle, in degrees counterclockwise*
        0 Add horizontal line*
        21,1,$1,$2,0,0,$3*%

    """.trimIndent()

    val turnedOval = """
        %AMHorizOval*
        0 Thick line with rounded ends*
        0 $1 width*
        0 $2 $3 position (X,Y) of the first rounded end (center of the circle)*
        0 $4 $5 position (X,Y) of the second rounded end (center of the circle)*
        0 Add line between two ends*
        20,1,$1,$2,$3,$4,$5,0*
        0 Add two circle primitives to create the rounded ends*
        1,1,$1,$2,$3*
        1,1,$1,$4,$5*%

    """.trimIndent()

    /** A polygon of [count] corners whose places and turn are given where it is used. */
    fun polygon(count: Int): String {
        val angle = 2 * count + 1
        val corners = (1..2 * count).joinToString(",") { "$$it" }
        return """
            %AM${ofCorners(count)}*
            0 Free polygon, $count corners , with rotation*
            0 The origin of the aperture is its center*
            0 number of corners: always $count*
            0 $1 to $${2 * count} corner X, Y*
            0 $$angle Rotation angle, in degrees counterclockwise*
            0 create outline with $count corners*
            4,1,$count,$corners,$1,$2,$$angle*%

        """.trimIndent()
    }

    /** A polygon of its own, of which only the turn is given where it is used. */
    fun freePolygon(number: Int, corners: List<Point>): String = buildString {
        append("%AMFreePoly$number*\n4,1,${corners.size},")
        for (i in 0..corners.size) {
            val corner = corners[i % corners.size]
            append(millimetres(corner.x)).append(',').append(millimetres(-corner.y)).append(',')
            if ((i + 1) % CORNERS_OF_LINE == 0) append('\n')
        }
        append("$1*%\n")
    }

    private const val CORNERS_OF_LINE = 20
}
