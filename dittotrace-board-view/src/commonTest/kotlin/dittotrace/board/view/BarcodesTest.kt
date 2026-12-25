package dittotrace.board.view

import dittotrace.barcode.Redundancy
import dittotrace.board.Barcode
import dittotrace.board.rotated
import dittotrace.geometry.Angle
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.inflate
import dittotrace.geometry.simplify
import dittotrace.geometry.subtract
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val UM = 1000

class BarcodesTest {
    private val random = Random(1)
    private val variables = mapOf("PART_NUMBER" to "PN12345", "VERSION" to "1.0")

    private fun barcode(kind: Barcode.Kind, text: String, size: Point = Point(10_000 * UM, 10_000 * UM), at: Point = Point.ZERO) =
        Barcode(Uuid.random(random), at, Layer.FRONT_SILK, text, kind, size = size, redundancy = Redundancy.MEDIUM, showsText = false)

    private fun form(barcode: Barcode): BarcodeForm {
        val board = board("").copy(variables = variables).edited { add(barcode) }
        var found: BarcodeForm? = null
        BoardView(texts(board)).forEach { found = (it as DrawnItem).form as BarcodeForm }
        return checkNotNull(found)
    }

    private fun check(barcode: Barcode, angle: Double = 0.0) {
        val upright = form(barcode.copy(at = Point.ZERO, showsText = false, isKnockout = false)).area
        val code = upright.rotated(Angle(angle), Point.ZERO).moved(barcode.at)
        val covered = PolygonSet()
        val placed = form(barcode.rotated(barcode.at, Angle(angle)) as Barcode).area
        placed.simplify()
        for (polygon in placed.polygons) covered.add(PolygonSet(polygon.contours.first()))
        covered.simplify()
        if (angle != 0.0) covered.inflate(1, CornerStyle.ROUNDED, 5 * UM)
        code.subtract(covered)
        assertTrue(code.area < 1.0, "${barcode.text}: ${code.area}")
    }

    @Test
    fun codesAreWhereTheyShouldBe() {
        fun at(x: Int, y: Int) = Point(x * UM, y * UM)
        val qr = Barcode.Kind.QR
        check(barcode(qr, "TEST1", at(2000, 2000)))
        check(barcode(qr, "TEST2", at(3000, 3000), at(5000, 3000)))
        check(barcode(qr, "TEST3", at(1500, 1500), at(-2000, -1000)))
        check(barcode(qr, "WITHTEXT", at(2500, 2500), at(1000, 2000)).copy(showsText = true))
        check(barcode(qr, "KNOCKOUT", at(2000, 2000), at(2000, 1000)).copy(isKnockout = true))
        check(barcode(qr, "ROTATED", at(2000, 2000), at(3000, 2000)), 45.0)
        check(barcode(Barcode.Kind.CODE_39, "CODE39TEST", at(3000, 800), at(4000, 1000)))
        check(barcode(Barcode.Kind.CODE_128, "CODE128", at(3500, 1000), at(1000, 4000)))
        check(barcode(Barcode.Kind.DATA_MATRIX, "DATAMATRIX", at(1800, 1800), at(3000, 3000)))
        check(barcode(Barcode.Kind.MICRO_QR, "microQR", at(1200, 1200), at(2000, 4000)))
        check(barcode(qr, "COMPLEX", at(2200, 2200), at(1500, 1500)).copy(showsText = true, isKnockout = true), 90.0)
    }

    @Test
    fun variablesAreInTheCode() {
        val shown = form(barcode(Barcode.Kind.QR, "\${PART_NUMBER}_\${VERSION}"))
        assertEquals("PN12345_1.0", shown.text)
        val plain = form(barcode(Barcode.Kind.QR, "PN12345_1.0"))
        assertTrue(plain.area.isNotEmpty())
        assertEquals(plain.area.polygons.size, shown.area.polygons.size)
        assertEquals(plain.box, shown.box)
    }

    @Test
    fun namesOfUnknownVariablesAreInCodesThatCanHoldThem() {
        val square = form(barcode(Barcode.Kind.QR, "\${UNDEFINED_VAR}"))
        assertEquals("\${UNDEFINED_VAR}", square.text)
        assertTrue(square.area.isNotEmpty())
        assertTrue(form(barcode(Barcode.Kind.CODE_39, "\${UNDEFINED_VAR}", Point(20_000 * UM, 5000 * UM))).area.isEmpty())
    }
}
