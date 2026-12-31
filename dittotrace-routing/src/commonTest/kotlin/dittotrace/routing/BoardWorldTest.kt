package dittotrace.routing

import dittotrace.board.Via
import dittotrace.board.project.openBoard
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.readsPlaces
import dittotrace.board.view.ViaItem
import dittotrace.geometry.CornerMode
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.model.Layer
import dittotrace.testkit.kicadFile
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoardWorldTest {
    private val innerLayer = Layer.inner(2)

    private fun book(name: String): RuleBook = assertNotNull(
        openBoard("qa/data/pcbnew/$name.kicad_pcb", StillWorld) { path -> runCatching { kicadFile(path) }.getOrNull() },
    ).rules

    /** A board with four copper layers, [items] and [rules]. */
    private fun bookOf(items: String, rules: String = ""): RuleBook {
        val layers = """(0 "F.Cu" signal) (4 "In1.Cu" signal) (6 "In2.Cu" signal) (2 "B.Cu" signal)"""
        val files = mapOf(
            "a.kicad_pcb" to """(kicad_pcb (version 20261217) (generator "test") (layers $layers) $items)""",
            "a.kicad_dru" to "(version 1) $rules",
        )
        val opened = assertNotNull(openBoard("a.kicad_pcb", StillWorld) { files[it]?.encodeToByteArray() })
        assertTrue(opened.ruleFaults.isEmpty())
        return opened.rules
    }

    private fun sizes(layer: Layer, kind: Via.Kind = Via.Kind.THROUGH): RouteSizes {
        val router = Router(book("via_stack_track_width"))
        val net = assertNotNull(router.board.nets.find("/DDR4-PS.CK_P"))
        val item = assertNotNull(router.itemsOf(net).firstOrNull())
        return router.sizes(SizeChoices(followsTrack = false, viaKind = kind), item, layer, item.anchor(0))
    }

    private fun Router.itemsOf(net: Int): List<RoutedItem> = buildList {
        book.facts.view.forEach { placed -> itemOf(placed)?.takeIf { it.net == net }?.let(::add) }
    }

    @Test
    fun sizesOfRulesAreThoseOfTheLayer() {
        val outer = sizes(Layer.FRONT_COPPER)
        val inner = sizes(innerLayer)
        assertEquals(listOf(170_000, 170_000, 200_000), listOf(outer.trackWidth, outer.pairWidth, outer.pairGap))
        assertEquals(listOf(100_000, 100_000, 160_000), listOf(inner.trackWidth, inner.pairWidth, inner.pairGap))
    }

    @Test
    fun viasOfAPairAreAsFarApartAsTheRulesAsk() {
        assertEquals(800_000, sizes(Layer.FRONT_COPPER).neededPairViaGap)
        assertEquals(400_000, sizes(innerLayer).neededPairViaGap)
    }

    @Test
    fun sizesOfViasAreThoseOfTheirKind() = assertEquals(listOf(800_000), sizes(Layer.FRONT_COPPER, Via.Kind.MICRO).via.diameters)

    @Test
    fun aRouteIsAsWideAsTheTrackThatThePointerIsNextTo() {
        val book = bookOf(
            """(net 1 "A") (footprint "a:b" (layer "F.Cu") (at 0 0) (pad "1" smd circle (at 0 0) (size 1 1) (layers "F.Cu") (net "A")))
            (segment (start 0 0) (end 5 0) (width 0.25) (layer "F.Cu") (net "A"))
            (segment (start 0 0) (end 0 -5) (width 0.5) (layer "F.Cu") (net "A"))""",
        )
        val router = Router(book)
        val pad = router.at(Point.ZERO).first { it is Solid }
        fun width(x: Int, y: Int): Int = router.sizes(SizeChoices(), pad, Layer.FRONT_COPPER, Point(x, y)).trackWidth
        assertEquals(listOf(250_000, 250_000, 250_000), listOf(width(0, 0), width(2_000_000, 0), width(100_000, 50_000)))
        assertEquals(listOf(500_000, 500_000), listOf(width(0, -2_000_000), width(50_000, -100_000)))
    }

    @Test
    fun holesOfViasGoThroughTheLayersOfTheVia() {
        val rules = BoardRoutingRules(book("issue24772/fw16_MCIO8i"))
        val routed = BoardWorld(rules)
        var vias = 0
        rules.book.facts.view.forEach { placed ->
            if (placed is ViaItem) {
                val via = routed.routed(placed).single() as RoutedVia
                assertEquals(via.layers, via.hole?.layers)
                vias++
            }
        }
        assertTrue(vias > 0)
    }

    private val stackedVias = bookOf(
        """(net 1 "A")
        (via micro (at 5 5) (size 0.3) (drill 0.15) (layers "F.Cu" "In1.Cu") (net "A") (uuid "00000000-0000-0000-0000-000000000001"))
        (via micro (at 5 5) (size 0.3) (drill 0.15) (layers "In1.Cu" "In2.Cu") (net "A") (uuid "00000000-0000-0000-0000-000000000002"))
        (generated (uuid "00000000-0000-0000-0000-000000000003") (type via_stack) (name "Stack") (layer "F.Cu")
        (members "00000000-0000-0000-0000-000000000001" "00000000-0000-0000-0000-000000000002"))""",
    )

    @Test
    fun viasOfAStackTakeRoutesButStay() {
        val world = BoardWorld(BoardRoutingRules(stackedVias)).world(CornerMode.MITERED_45)
        val vias = world.at(Point(5_000_000, 5_000_000)).filterIsInstance<RoutedVia>()
        assertEquals(2, vias.size)
        assertTrue(vias.all { it.isRoutable && it.isLocked })
    }

    @Test
    fun viasOfAStackAreInTheWayOfOtherNets() {
        val world = BoardWorld(BoardRoutingRules(stackedVias)).world(CornerMode.MITERED_45)
        val intruder = RoutedVia(Point(5_000_000, 5_000_000), ViaForm(listOf(300_000), 150_000, LayerRange.of(0, 3)), 99)
        assertNotNull(world.firstObstacle(intruder))
    }

    @Test
    fun aDraggedViaKeepsItsWiderHoles() {
        val book = bookOf(
            """(net 1 "A") (via (at 0 0) (size 0.6) (drill 0.3) (backdrill (size 0.5) (layers "B.Cu" "In2.Cu"))
            (tertiary_drill (size 0.4) (layers "F.Cu" "In1.Cu")) (front_post_machining countersink (size 1) (angle 90))
            (layers "F.Cu" "B.Cu") (net "A"))""",
        )
        val before = book.facts.board.all<Via>().single()
        assertNotNull(before.stack.secondDrill)
        assertNotNull(before.stack.thirdDrill)
        assertNotNull(before.stack.front.mouth)
        val router = Router(book, random = Random(1))
        val placed = buildList { book.facts.view.forEach { if (it is ViaItem) add(it) } }
        assertNull(router.startDrag(Point.ZERO, placed))
        assertTrue(router.move(Point(2_000_000, 1_000_000)))
        router.fix(Point(2_000_000, 1_000_000), isLast = true)
        val after = router.commit().all<Via>().single()
        assertEquals(Point(2_000_000, 1_000_000), after.at)
        assertEquals(before.stack, after.stack)
    }

    @Test
    fun viasHaveTheShapeOfTheLayer() {
        val form = ViaForm(listOf(400_000, 450_000, 400_000), 100_000, LayerRange.of(0, 5), ViaForm.Mode.FRONT_INNER_BACK)
        val world = worldOf(MockRules(), RoutedVia(Point.ZERO, form, 1))
        fun hits(layer: Int): Boolean {
            // 510 µm from the middle of the via, 10 µm too far for the outer layers.
            val beside = Segment(Point(-1_000_000, 510_000), Point(1_000_000, 510_000))
            return world.firstObstacle(RoutedSegment(beside, 200_000, LayerRange.of(layer), 2)) != null
        }
        assertEquals(listOf(false, true, true, false), listOf(0, 1, 4, 5).map(::hits))
    }

    @Test
    fun conditionsThatAskWhereThingsAreAreKnown() {
        fun reads(condition: String): Boolean =
            bookOf("", """(rule "r" (condition "$condition") (constraint clearance (min 1mm)))""").readsPlaces(ConstraintKind.CLEARANCE)
        for (still in listOf("A.NetClass == 'Power'", "A.Type == 'via'", "A.NetName == '/VCC'")) assertFalse(reads(still), still)
        for (function in listOf("Courtyard", "FrontCourtyard", "BackCourtyard", "Area")) {
            assertTrue(reads("A.intersects$function('U1')"), function)
        }
        for (moving in listOf("A.enclosedByArea('Z')", "A.insideCourtyard('U1')", "A.insideArea('Z')")) assertTrue(reads(moving), moving)
    }

    @Test
    fun onlyTheRulesOfAConstraintMakeItAskForPlaces() {
        val book = book("component_classes_drc")
        assertTrue(book.readsPlaces(ConstraintKind.ASSERTION))
        assertFalse(book.readsPlaces(ConstraintKind.CLEARANCE))
        assertFalse(book.readsPlaces(ConstraintKind.PAIR_GAP))
    }

    @Test
    fun theGapOfViasKeepsHolesAndCopperApart() {
        val sizes = RouteSizes(via = ViaForm(listOf(600_000), 300_000, BOTH), pairViaGap = 200_000)
        assertEquals(200_000, sizes.neededPairViaGap)
        assertEquals(250_000, sizes.copy(pairHoleToHole = 500_000, pairCopperToHole = 400_000).neededPairViaGap)
        assertEquals(600_000, sizes.copy(pairHoleToHole = 900_000, pairCopperToHole = 400_000).neededPairViaGap)
    }
}
