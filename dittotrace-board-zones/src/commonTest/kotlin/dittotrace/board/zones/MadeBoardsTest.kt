package dittotrace.board.zones

import dittotrace.board.rules.LeastSizes
import dittotrace.board.rules.RuleSettings
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.TextForm
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.collides
import dittotrace.geometry.crossings
import dittotrace.geometry.distanceTo
import dittotrace.geometry.intersect
import dittotrace.geometry.outline
import dittotrace.geometry.toList
import dittotrace.model.Layer
import dittotrace.nets.NetClass
import dittotrace.nets.NetClasses
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private val CLOSE = RuleSettings(LeastSizes(clearance = 200_000))

private fun square(size: Int, from: Int = 0) = "$from $from, $size $from, $size $size, $from $size"

private fun thieving(size: Int, pattern: String, layer: String = "F.Cu"): PolygonSet {
    val zone = zoneText(square(size), layer = layer, fill = "(mode thieving) $pattern (island_removal_mode 1)")
    return Filled(book(zone)).zones.single().fill(Layer.ofFileName(layer))
}

private fun via(x: Double, y: Double, size: Double, drill: Double) =
    "(via (at $x $y) (size $size) (drill $drill) (layers \"F.Cu\" \"B.Cu\") (net \"GND\") (uuid \"${nextId()}\"))"

/** Fills boards made for one question each. */
class MadeBoardsTest {
    @Test
    fun anOvalPadGetsFourSlantedSpokes() {
        val pad =
            "(footprint \"test:pad\" (layer \"F.Cu\") (uuid \"${nextId()}\") (at 100 100) (pad \"1\" smd oval (at 0 0) (size 3 3.2) " +
                "(layers \"F.Cu\") (net \"GND\") (thermal_bridge_angle 45) (uuid \"${nextId()}\")))"
        val track = "(segment (start 100 95.7) (end 105 100.7) (width 0.2) (layer \"F.Cu\") (net \"SIG\") (uuid \"${nextId()}\"))"
        val filled = Filled(book(pad + track + zoneText(square(106, 94), "GND")))
        val zone = filled.zones.single()
        val middle = filled.pads.single().placed.area(Layer.FRONT_COPPER, zone.item.style.thermalGap / 2, 20_000, ErrorSide.OUTSIDE)
        val crossings = zone.fill().polygons.flatMap { piece -> piece.outline.crossings(middle.outline(0)).map { it.at } }
        assertEquals(8, crossings.distinct().size)
    }

    @Test
    fun aHatchHasARingOnlyAroundViasWithSpokes() {
        val areas = listOf("yes", "").map { join ->
            val zone = zoneText(
                square(19, 1),
                "GND",
                more = "(connect_pads $join (clearance 0.5)) (min_thickness 0.2)",
                fill = "(mode hatch) (thermal_gap 0.5) (thermal_bridge_width 0.5) (hatch_gap 0.5) (hatch_thickness 0.3)",
            )
            Filled(book(via(10.0, 10.0, 2.0, 1.0) + zone, CLOSE)).zones.single().fill().area
        }
        assertTrue(areas[1] > areas[0] + SQUARE_MM / 5)
    }

    @Test
    fun aSmallViaIsJoinedWhereverItIsInAHatch() {
        val zone = zoneText(
            square(20),
            "GND",
            more = "(connect_pads yes (clearance 0.5)) (min_thickness 0.2)",
            fill = "(mode hatch) (hatch_gap 2) (hatch_thickness 0.3)",
        )
        repeat(8) { x ->
            repeat(8) { y ->
                val filled = Filled(book(via(9 + x * 2.3 / 8, 9 + y * 2.3 / 8, 0.4, 0.2) + zone, CLOSE))
                assertTrue(filled.vias.single().shape(Layer.FRONT_COPPER).collides(filled.zones.single().fill()), "$x $y")
            }
        }
    }

    @Test
    fun thievingMakesWholeDots() {
        val fill = thieving(10, "(thieving (type dots) (size 0.5) (gap 2) (width 0.3) (stagger no) (orientation 0))")
        assertTrue(fill.outlineCount in 6..12, "${fill.outlineCount}")
        assertTrue(fill.polygons.all { it.outline.area >= 0.9 * PI * 250_000.0 * 250_000 })
    }

    @Test
    fun thievingWorksInInkToo() {
        assertTrue(thieving(10, "(thieving (type dots) (size 0.5) (gap 1.5))", "F.SilkS").outlineCount > 5)
    }

    @Test
    fun everyOtherRowOfDotsCanBeShifted() {
        val (plain, shifted) = listOf("no", "yes").map {
            thieving(20, "(thieving (type dots) (size 0.5) (gap 2) (stagger $it))").outlineCount
        }
        assertNotEquals(plain, shifted)
        assertTrue(shifted in plain / 2..plain * 2)
    }

    @Test
    fun thievingMakesWholeSquares() {
        val fill = thieving(10, "(thieving (type squares) (size 0.6) (gap 2))")
        assertTrue(fill.outlineCount in 6..12)
        assertTrue(fill.polygons.all { it.outline.area >= 0.9 * 600_000.0 * 600_000 })
    }

    @Test
    fun manyDotsAreNoTrouble() {
        assertTrue(thieving(100, "(thieving (type dots) (size 0.3) (gap 1))").outlineCount > 4000)
    }

    @Test
    fun thievingCanBeAHatch() {
        val fill = thieving(10, "(thieving (type hatch) (gap 2) (width 0.3))")
        assertEquals(1, fill.outlineCount)
        assertTrue(fill.cornerCount > 30)
        with(fill.box) { assertTrue(left < MM / 2 && top < MM / 2 && right > 9_500_000 && bottom > 9_500_000) }
    }

    @Test
    fun aPadKeepsItsRingWhereAnotherNetOnlyHasAnOutline() {
        val ground = zoneText("0 0, 30 0, 30 20, 0 20", "GND", "In1.Cu", "(connect_pads (clearance 0.5)) (min_thickness 0.2)")
        // The strip that holds the pad is too narrow for this zone, so its copper never gets there.
        val power = zoneText(
            "13.5 9.75, 18 9.75, 18 0, 30 0, 30 20, 18 20, 18 10.25, 13.5 10.25",
            "VCC",
            "In1.Cu",
            "(priority 5) (connect_pads yes (clearance 0.5)) (min_thickness 4)",
        )
        val pad = "(footprint \"test:pad\" (layer \"F.Cu\") (uuid \"${nextId()}\") (at 0 0) (pad \"1\" thru_hole circle (at 15 10) " +
            "(size 1.5 1.5) (drill 0.8) (layers \"*.Cu\") (remove_unused_layers yes) (keep_end_layers yes) (net \"GND\") " +
            "(uuid \"${nextId()}\")))"
        val filled = Filled(book(ground + power + pad, CLOSE))
        val layer = Layer.ofFileName("In1.Cu")
        val other = filled.zone("VCC", layer).fill(layer)
        assertTrue(other.isNotEmpty() && !other.contains(Point(15 * MM, 10 * MM)))
        assertTrue(filled.connectivity.hasRing(filled.pads.single().key, layer))
        val fill = filled.zone("GND", layer).fill(layer)
        val around = List(16) {
            PI / 8 * it
        }.map { Point(15 * MM + (1_600_000 * cos(it)).toInt(), 10 * MM + (1_600_000 * sin(it)).toInt()) }
        assertTrue(around.any { fill.contains(it) })
    }

    @Test
    fun aZoneWaitsForOnesJustInReach() {
        val gap = 2 * MM + MARGIN + FINE / 2
        val left = 100.0 + gap / 1e6
        val first = zoneText("$left 0, ${left + 2} 0, ${left + 2} 10, $left 10", "NET_A")
        val teeth = (0 until 1000).joinToString("") { ", 0 ${(99_950 - it * 100) / 1000.0}, 1 ${(99_900 - it * 100) / 1000.0}" }
        val second = zoneText("1 0, 100 0, 100 100, 1 100$teeth", "NET_B", more = "(priority 1)")
        val classes = NetClasses(default = NetClass("Default", clearance = 2 * MM))
        val filled = Filled(book(first + second, classes = classes))
        val (a, b) = listOf("NET_A", "NET_B").map { filled.zone(it).fill() }
        assertTrue(a.isNotEmpty() && b.isNotEmpty())
        assertFalse(a.collides(b, 2 * MM + MARGIN + FINE * 3 / 4))
    }

    @Test
    fun aZoneKeepsOffTextsInCopper() {
        val label =
            "(footprint \"test:label\" (layer \"F.Cu\") (uuid \"${nextId()}\") (at 0 0) (property \"Label\" \"TEST\" (at 10 10 0) " +
                "(layer \"F.Cu\") (uuid \"${nextId()}\") (effects (font (size 1.5 1.5) (thickness 0.3)))))"
        val filled = Filled(book(label + zoneText(square(20), more = "(connect_pads (clearance 0.4))")))
        val fill = filled.zones.single().fill()
        assertTrue(fill.contains(Point(10 * MM, 15 * MM)))
        val texts = ArrayList<PolygonSet>()
        filled.book.facts.view.forEach { item ->
            val form = (item as? DrawnItem)?.form
            if (form is TextForm && Layer.FRONT_COPPER in item.layers) texts += form.glyphArea(FINE, ErrorSide.INSIDE)
        }
        assertTrue(texts.single().isNotEmpty())
        assertTrue(texts.single().also { it.intersect(fill) }.isEmpty())
    }

    @Test
    fun theFourSpokesToARoundPadAreAlike() {
        val filled = Filled(book(via(10.0, 10.0, 2.0, 1.0) + zoneText(square(20), "GND", more = "(connect_pads (clearance 0.5))")))
        val corners = filled.zones.single().fill().polygons.flatMap { it.outline.points.toList() }
        for (p in corners) {
            val turned = Point(20 * MM - p.y, p.x)
            assertTrue(corners.any { it.distanceTo(turned) <= 2 }, "$p")
        }
    }

    @Test
    fun aClassThatNoNetIsInDoesNotChangeAFill() {
        val items = zoneText(square(20), "GND") + via(10.0, 10.0, 2.0, 1.0) +
            "(segment (start 3 3) (end 17 5) (width 0.2) (layer \"F.Cu\") (net \"SIG\") (uuid \"${nextId()}\"))"
        val (plain, other) = listOf(emptyList(), listOf(NetClass("Wide", clearance = 5 * MM))).map { classes ->
            val filled = Filled(book(items, CLOSE, NetClasses(NetClass("Default", clearance = MM / 5), classes.associateBy { it.name })))
            filled.zones.single().fill().polygons.map { it.outline.points.toList() }
        }
        assertEquals(plain, other)
    }

    @Test
    fun aFillFollowsAnArcWhosePointInBetweenIsNotHalfway() {
        val radius = 10 * MM * sqrt(2.0)
        val between = "${10 + radius / MM * cos(PI / 9)} ${10 + radius / MM * sin(PI / 9)}"
        fun shape(kind: String, places: String) =
            "($kind $places (stroke (width 0.1) (type solid)) (layer \"Edge.Cuts\") (uuid \"${nextId()}\"))"
        val edges = shape("gr_line", "(start 20 0) (end 0 0)") + shape("gr_line", "(start 0 0) (end 0 20)") +
            shape("gr_line", "(start 0 20) (end 20 20)") + shape("gr_arc", "(start 20 0) (mid $between) (end 20 20)")
        val filled = Filled(book(edges + zoneText("0 0, 30 0, 30 20, 0 20", "GND"), RuleSettings(LeastSizes(edgeClearance = MM / 2))))
        val far = filled.zones.single().fill().polygons.flatMap { it.outline.points.toList() }.filter { it.x > 21 * MM }
        assertTrue(far.size > 5)
        for (p in far) assertEquals(radius - MM / 2, p.distanceTo(Point(10 * MM, 10 * MM)), 6_000.0)
    }
}
