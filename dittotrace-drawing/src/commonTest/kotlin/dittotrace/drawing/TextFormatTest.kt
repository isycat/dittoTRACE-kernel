package dittotrace.drawing

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextFormatTest {
    private val plain = TextFormat(Point(200, 200))
    private val bold = plain.copy(isBold = true)

    @Test
    fun compare() {
        val larger = listOf<(TextFormat) -> TextFormat>(
            { it.copy(face = "Arial") },
            { it.copy(horizontal = HorizontalAlign.RIGHT) },
            { it.copy(vertical = VerticalAlign.BOTTOM) },
            { it.copy(angle = Angle.QUARTER) },
            { it.copy(thickness = 1) },
            { it.copy(isItalic = true) },
            { it.copy(isBold = true) },
            { it.copy(color = Color.ofBytes(132, 0, 0)) },
            { it.copy(isMirrored = true) },
            { it.copy(size = Point(201, 200)) },
            { it.copy(size = Point(200, 201)) },
            { it.copy(isKeptUpright = true) },
            { it.copy(lineSpacing = 1.5) },
        )
        assertEquals(0, plain.compareTo(plain.copy()))
        for (change in larger) {
            assertTrue(change(plain) > plain)
            assertTrue(plain < change(plain))
        }
        assertTrue(plain > plain.copy(isMultiline = false))
    }

    @Test
    fun boldFlagLeavesStoredThicknessAlone() = assertEquals(30, plain.copy(thickness = 30).copy(isBold = true).thickness)

    @Test
    fun effectiveWidthAppliesBoldMultiplierForStroke() {
        assertEquals(10, plain.copy(thickness = 10).penWidth())
        assertEquals(16, bold.copy(thickness = 10).penWidth())
        assertEquals(10, bold.copy(thickness = 10, face = "Arial").penWidth())
    }

    @Test
    fun effectiveWidthAutoBoldMatchesLegacy() = assertEquals(boldPenWidth(200), bold.penWidth())

    @Test
    fun migrateLegacyBoldStrokeWidthRecoversBase() {
        val migrated = bold.copy(thickness = 32).withoutBoldThickness()
        assertEquals(20, migrated.thickness)
        assertEquals(32, migrated.penWidth())
        assertEquals(32, plain.copy(thickness = 32).withoutBoldThickness().thickness)
        assertEquals(0, bold.withoutBoldThickness().thickness)
        val tiny = bold.copy(thickness = 2).withoutBoldThickness()
        assertEquals(2, tiny.thickness)
        assertEquals(3, tiny.penWidth())
    }

    @Test
    fun autoThicknessOffFreezesBaseNotEffective() {
        val fixed = bold.withAutomaticThickness(false)
        assertEquals(normalPenWidth(200), fixed.thickness)
        assertEquals(bold.penWidth(), fixed.penWidth())
    }
}
