package dittotrace.board.generators

import dittotrace.board.Board
import dittotrace.board.Drill
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.Via
import dittotrace.board.find
import dittotrace.board.project.openBoard
import dittotrace.board.rules.RuleBook
import dittotrace.board.shape
import dittotrace.board.view.PadItem
import dittotrace.board.zones.ZoneFiller
import dittotrace.drawing.addTo
import dittotrace.files.fill
import dittotrace.files.with
import dittotrace.geometry.Box
import dittotrace.geometry.Circle
import dittotrace.geometry.Disc
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.collides
import dittotrace.geometry.distanceTo
import dittotrace.geometry.toList
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.testkit.kicadFile
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ViaStitchTest {
    private val random = Random(4)
    private val pitch = mm(2.0)
    private val template = Via(Uuid.random(random), Point.ZERO, PadStack(PadShape(size = mm(0.6, 0.6)), Drill(mm(0.3, 0.3))))
    private val plain = ViaStitch(square(2.0, 2.0, 18.0, 18.0), "GND", pitch, via = template, seed = 1234)

    private fun square(left: Double, top: Double, right: Double, bottom: Double): Polyline =
        Polyline(listOf(mm(left, top), mm(right, top), mm(right, bottom), mm(left, bottom)), closed = true)

    private fun area(line: Polyline) = PolygonSet(mutableListOf(Polygon(mutableListOf(line))))

    private fun zone(layers: String, right: Double) =
        """(zone (net "GND") (layers $layers) (fill yes) (polygon (pts (xy 0 0) (xy $right 0) (xy $right 20) (xy 0 20))))"""

    private fun filled(book: RuleBook): RuleBook = book.after(ZoneFiller(book).fill().board)

    private val sides = """"F.Cu" "B.Cu""""
    private val book by lazy { filled(bookOf(zone(sides, 20.0), copper = 2)) }

    private fun newStitch() = newGenerator(ViaStitch.TYPE, ViaStitch.NAME, random)

    private fun RuleBook.stitched(stitch: ViaStitch) = after(withViaStitch(stitch, newStitch(), random))

    /** The board with its stitching changed and its vias made anew. */
    private fun RuleBook.changed(change: (ViaStitch) -> ViaStitch): RuleBook {
        val generator = facts.board.generator
        return after(withViaStitch(change(assertNotNull(ViaStitch.of(generator))), generator, random))
    }

    private val RuleBook.vias: List<Via> get() = facts.board.run { viasOf(generator) }
    private val RuleBook.places: Set<Point> get() = vias.map { it.at }.toSet()

    @Test
    fun placesAlongAFenceHaveThePitch() {
        val way = area(square(0.0, 0.0, 20.0, 10.0))
        val none = PolygonSet()
        val places = StitchPlacer.fenceAlong(way, none, pitch) { true }
        assertTrue(places.size in 26..30)
        assertTrue(places.all { way.collides(it, 1_000) })
        for ((i, a) in places.withIndex()) for (b in places.drop(i + 1)) assertTrue(a.distanceTo(b) >= pitch * 0.69999)
        val left = StitchPlacer.fenceAlong(way, none, pitch) { it.x < mm(10.0) }
        assertTrue(left.isNotEmpty() && left.size < places.size && left.all { it.x < mm(10.0) })
        assertEquals(emptyList(), StitchPlacer.fenceAlong(way, none, 0) { true })
        assertEquals(emptyList(), StitchPlacer.fenceAlong(way, none, -1) { true })
    }

    @Test
    fun aFenceIsOnBothSidesOfATrack() {
        val reach = 0.607
        val track = area(square(0.0, 9.9, 20.0, 10.1))
        val way = area(square(-reach, 10 - reach, 20 + reach, 10 + reach))
        val places = StitchPlacer.fenceAlong(way, track, pitch) { true }
        val above = places.filter { it.y < mm(10.0) }.map { it.x }.sorted()
        assertTrue(above.size >= 8)
        assertTrue(places.count { it.y > mm(10.0) } >= 8)
        for ((a, b) in above.zipWithNext()) assertTrue(b - a >= (pitch * 0.7).toInt())
    }

    @Test
    fun aGuardedNetIsFencedByVias() {
        val track = """(segment (start 0 10) (end 20 10) (width 0.2) (layer "F.Cu") (net "SIG"))"""
        val now = filled(bookOf(zone(sides, 20.0) + track, copper = 2)).stitched(plain.guarding("SIG").copy(pitch = mm(1.0)))
        assertTrue(now.vias.size > 20)
        for (p in now.places) assertTrue(abs(p.y - mm(10.0)) in mm(0.6)..mm(0.62), "$p")
    }

    @Test
    fun aStitchIsReadAsItWasWritten() {
        val staggered = plain.withLayout(ViaStitch.Layout.STAGGERED).without(mm(6.0, 6.0))
        val generator = staggered.addTo(newStitch())
        val again = assertNotNull(ViaStitch.of(reread(book.facts.board.edited { add(generator) }).generator))
        assertEquals(staggered.outline.points.toList(), again.outline.points.toList())
        assertEquals(setOf(Point(3, 3)), again.emptyCells)
        fun ViaStitch.rest() = copy(outline = plain.outline, via = null)
        assertEquals(staggered.rest(), again.rest())
        assertEquals(mm(0.6) to mm(0.3), again.via?.run { width(first) to drill })
    }

    @Test
    fun emptyPlacesAreForgottenWithTheLayout() {
        val p = mm(6.0, 6.0)
        val empty = plain.without(p)
        fun ViaStitch.hasEmpty() = emptyCells.isNotEmpty() || emptyPlaces.isNotEmpty()
        assertTrue(empty.hasEmpty())
        assertFalse(empty.withLayout(ViaStitch.Layout.STAGGERED).hasEmpty())
        val scattered = empty.withLayout(ViaStitch.Layout.SCATTERED)
        assertFalse(scattered.hasEmpty())
        assertEquals(setOf(p) to emptySet(), scattered.without(p).run { emptyPlaces to emptyCells })
        assertFalse(empty.guarding("SIG").hasEmpty())
        assertTrue(empty.withLayout(ViaStitch.Layout.GRID).guarding(null).hasEmpty())
        assertEquals(setOf(Point(-2, -3)), ViaStitch.of(plain.without(mm(-4.0, -6.0)).addTo(newStitch()))?.emptyCells)
    }

    @Test
    fun aGridStaysWhereItIs() {
        val first = book.stitched(plain)
        assertTrue(first.places.size > 10)
        val back = first.changed { it.withLayout(ViaStitch.Layout.SCATTERED) }.changed { it.withLayout(ViaStitch.Layout.GRID) }
        assertEquals(first.places, back.places)
        val coarse = first.changed { it.copy(pitch = mm(3.0)) }
        assertTrue(coarse.places.isNotEmpty())
        for (p in coarse.changed { it.copy(pitch = pitch) }.places) assertEquals(0 to 0, p.x % pitch to p.y % pitch)
    }

    @Test
    fun viasThatFitStay() {
        val first = book.stitched(plain)
        val places = first.places.toList()
        for ((i, a) in places.withIndex()) for (b in places.drop(i + 1)) assertTrue(a.distanceTo(b) >= pitch - 1)
        assertEquals(first.vias.map { it.id }.toSet(), first.changed { it }.vias.map { it.id }.toSet())
    }

    @Test
    fun scatteredViasStayToo() {
        val first = book.stitched(plain.withLayout(ViaStitch.Layout.SCATTERED))
        assertTrue(first.places.size > 10)
        assertEquals(first.vias.map { it.id }.toSet(), first.changed { it }.vias.map { it.id }.toSet())
        val victim = first.vias.first()
        assertEquals(first.places - victim.at, first.changed { it.without(victim.at) }.places)
    }

    @Test
    fun emptyPlacesHaveNoVias() {
        val first = book.stitched(plain)
        val victims = first.vias.take(3)
        val one = first.changed { it.without(victims[0].at) }
        assertEquals((first.vias - victims[0]).map { it.id }.toSet(), one.vias.map { it.id }.toSet())
        assertEquals(first.places, one.changed { it.with(victims[0].at) }.places)
        val three = first.changed { victims.fold(it) { stitch, via -> stitch.without(via.at) } }
        assertEquals(first.vias.size - 3, three.vias.size)
        assertEquals(first.places, three.changed { it.full() }.places)
    }

    @Test
    fun twoLayersOfCopperAreEnough() {
        val layers = zone(""""In1.Cu" "In2.Cu"""", 20.0) + zone(""""F.Cu"""", 10.0)
        val places = filled(bookOf(layers)).stitched(plain).places
        assertTrue(places.size > 10)
        assertTrue(places.any { it.x < mm(8.0) })
        assertTrue(places.any { it.x > mm(12.0) })
    }

    /** The board of KiCad's called [name], filled and with its stitching made anew. */
    private fun stitchedKicadBoard(name: String): RuleBook {
        val filled = filled(kicadBoard(name).rules)
        return filled.after(filled.regenerated(filled.facts.board.generator, random))
    }

    @Test
    fun innerLayersAreJoinedWhereTheOuterOneEnds() {
        val now = stitchedKicadBoard("issue25303")
        val edge = mm(107.0)
        assertTrue(now.places.size > 100)
        assertTrue(now.places.count { it.x < edge } > 20)
        assertTrue(now.places.count { it.x >= edge } > 20)
        assertTrue(now.places.maxOf { it.x } > mm(122.0))
        val stitch = assertNotNull(ViaStitch.of(now.facts.board.generator))
        for (via in now.vias) {
            assertEquals(stitch.net, now.facts.board.nets.name(via.net))
            assertTrue(area(stitch.outline).contains(via.at))
        }
    }

    @Test
    fun aPlaneWithThousandsOfCornersIsStitched() {
        val path = "demos/tiny_tapeout/tinytapeout-demo.kicad_pcb"
        val book = assertNotNull(openBoard(path, StillWorld) { runCatching { kicadFile(it) }.getOrNull() }).rules
        val now = book.stitched(plain.copy(outline = square(52.0, 50.0, 165.0, 137.0)))
        assertTrue(now.places.size > 250, "${now.places.size}")
    }

    @Test
    fun viasKeepOffPadsOfTheirOwnNet() {
        val now = stitchedKicadBoard("issue25265")
        assertTrue(now.places.size > 100)
        for (via in now.vias) {
            val ring = Disc(Circle(via.at, via.width(via.first) / 2))
            val around = Box(via.at.x, via.at.y, via.at.x, via.at.y).inflated(ring.circle.radius)
            val shapes = listOf(Layer.FRONT_COPPER, Layer.BACK_COPPER).flatMap { layer ->
                buildList { now.facts.view.forEach(layer, around) { if (it is PadItem) add(it.shape(layer)) } }
            }
            assertTrue(shapes.none { it.collides(ring, 0, null) }, "${via.at}")
        }
    }

    @Test
    fun viasKeepOutOfAreasOfFootprints() {
        val now = stitchedKicadBoard("stitch_fp_rulearea")
        val keepout = now.facts.zones.single { it.parent != null && it.item.rule?.forbidsVias == true }.outline
        assertTrue(now.places.size > 20)
        assertTrue(now.places.none(keepout::contains))
    }

    @Test
    fun ofTwoViasInACellTheOneOfTheLowerIdStays() {
        val ids = listOf(1, 2).map { assertNotNull(Uuid.parse("00000000-0000-0000-0000-00000000000$it")) }
        val net = assertNotNull(book.facts.board.nets.find("GND"))
        for (order in listOf(ids, ids.reversed())) {
            val vias = order.map { template.copy(id = it, at = mm(10.0, 10.0), net = net, isFree = true) }
            val generator = plain.addTo(newStitch()).copy(members = order)
            val board: Board = book.facts.board.edited {
                vias.forEach(::add)
                add(generator)
            }
            val made = book.after(board).run { after(regenerated(generator, random)) }.vias.map { it.id }
            assertTrue(ids[0] in made && ids[1] !in made)
        }
    }

    @Test
    fun aNetThatIsGoneHasNoVias() {
        val first = book.stitched(plain)
        val renamed = first.after(
            first.facts.board.run {
                copy(nets = nets.edited { set(first.vias.first().net, get(first.vias.first().net).copy(name = "SIG")) })
            },
        )
        assertEquals(emptyList(), renamed.changed { it }.vias)
        val followed = renamed.facts.board.generator.withNets { if (it == "GND") "SIG" else it }
        assertEquals("SIG", ViaStitch.of(followed)?.net)
        assertEquals(first.places, renamed.after(renamed.regenerated(followed, random)).places)
        assertNull(ViaStack.of(followed))
    }
}
