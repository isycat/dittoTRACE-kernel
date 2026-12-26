package dittotrace.drawing.files

import dittotrace.drawing.Figure
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PictureTracingTest {
    private val dot = 100_000.0

    /** A picture that is as dark at each dot as [ink] says, from 0 to 1. */
    private fun picture(size: Int, ink: (Double, Double) -> Double) = GreyPicture(
        size,
        size,
        ByteArray(size * size) { i -> (255 - 255 * ink(i % size + 0.5, i / size + 0.5).coerceIn(0.0, 1.0)).toInt().toByte() },
    )

    private fun lines(picture: GreyPicture, use: PictureUse = PictureUse(dot)) =
        tracePicture(picture, use).shapes.map { (it.graphic.figure as Figure.Polygon).line }

    /** The area in dots. */
    private fun area(picture: GreyPicture, use: PictureUse = PictureUse(dot)) = lines(picture, use).sumOf { abs(it.signedArea) } / dot / dot

    @Test
    fun aSquareKeepsItsSizeAndPlace() {
        val square = picture(20) { x, y -> if (x in 5.0..15.0 && y in 5.0..15.0) 1.0 else 0.0 }
        val line = lines(square).single()
        assertEquals(1_000_000.0, line.box.width.toDouble(), 10_000.0)
        assertEquals(0.0, line.box.center.x.toDouble(), 10_000.0)
        assertEquals(100.0, area(square), 2.0)
    }

    @Test
    fun aSoftRingIsRoundAndHasAHole() {
        fun ring(x: Double, y: Double) = hypot(x - 50, y - 50).let { minOf(40 - it, it - 20) + 0.5 }
        val picture = picture(100, ::ring)
        assertEquals(PI * (1600 - 400), area(picture, PictureUse(dot, smoothing = 0.1)), 12.0)
        assertEquals(1, lines(picture).size)
        assertTrue(lines(picture).single().size < 120)
    }

    @Test
    fun lightPartsAreTracedWhereAsked() {
        val picture = picture(20) { x, _ -> if (x < 10) 1.0 else 0.0 }
        assertEquals(200.0, area(picture, PictureUse(dot, isInverted = true)), 12.0)
        assertTrue(lines(picture, PictureUse(dot, isInverted = true)).single().box.center.x > 0)
    }

    @Test
    fun specksAreLeftOut() {
        val picture = picture(20) { x, y -> if (x in 3.0..4.0 && y in 3.0..4.0) 1.0 else 0.0 }
        assertEquals(0, lines(picture).size)
        assertEquals(1, lines(picture, PictureUse(dot, smoothing = 0.1, leastArea = 0.1)).size)
    }

    @Test
    fun linesOfOneDotStay() {
        val picture = picture(40) { x, y -> if (y in 20.0..21.0 && x in 5.0..35.0) 1.0 else 0.0 }
        assertEquals(30.0, area(picture), 2.0)
    }

    @Test
    fun coloursAreAsLightAsTheyLook() {
        val picture = GreyPicture.ofColors(4, 1, intArrayOf(-1, 0, 0xFF000000.toInt(), 0xFF00FF00.toInt()))
        assertEquals(listOf(255, 255, 0, 149), picture.dots.map { it.toInt() and 255 })
    }
}
