package dittotrace.autorouting

import dittotrace.board.Board
import dittotrace.board.Track
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.checks.BoardReport
import dittotrace.board.checks.Violation
import dittotrace.board.files.readBoard
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.RuleFile
import dittotrace.board.rules.RuleSettings
import dittotrace.board.rules.layers
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.board.view.PadItem
import dittotrace.board.zones.ZoneFiller
import dittotrace.expressions.Surroundings
import dittotrace.geometry.Box
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.distanceTo
import dittotrace.geometry.nearestPoint
import dittotrace.maths.squareRootFloor
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.nets.NetClasses
import dittotrace.work.StopSign
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AutoRouterTest {
    /** Nets that all have to cross each other on their way from one side to the other. */
    private val crossing = book((0 until 6).joinToString("") { pad("N$it", 5, 5 + 3 * it) + pad("N$it", 35, 20 - 3 * it) })

    @Test
    fun allNetsAreRoutedWithoutFaults() {
        val result = crossing.route()
        assertEquals(6, result.wanted)
        assertEquals(emptyList(), result.open)
        assertEquals(result.board.all<Via>().size, result.vias)
        crossing.assertSound(result.board, gaps = 0)
        for (track in result.board.all<TrackSegment>()) assertNotEquals(null, Direction.of(track.end - track.start), "$track")
    }

    @Test
    fun onlyChosenNetsAreRouted() {
        val chosen = setOf(crossing.net("N1"), crossing.net("N4"))
        val result = crossing.route(AutoRouteOptions(nets = chosen))
        assertEquals(2, result.wanted)
        assertEquals(chosen, result.board.all<Track>().mapTo(HashSet()) { it.net })
        crossing.assertSound(result.board, gaps = 4)
    }

    @Test
    fun nothingIsLaidOutOfTheArea() {
        val area = Box(0, 0, 40 * MM, 7 * MM)
        val book = book(pad("A", 5, 5) + pad("A", 15, 5) + pad("B", 5, 20) + pad("B", 15, 20))
        val result = book.route(AutoRouteOptions(area = area))
        assertTrue(result.board.all<TrackSegment>().isNotEmpty())
        assertTrue(result.board.all<TrackSegment>().all { it.start in area && it.end in area })
        assertEquals(listOf(OpenJoint.Reason.OUT_OF_AREA), result.open.map { it.reason })
    }

    @Test
    fun tracksKeepToTheLayers() {
        val result = crossing.route(AutoRouteOptions(layers = LayerSet.of(listOf(Layer.FRONT_COPPER))))
        assertEquals(setOf(Layer.FRONT_COPPER), result.board.all<Track>().mapTo(HashSet()) { it.layer })
        assertEquals(0, result.vias)
        crossing.assertSound(result.board, gaps = result.open.size)
    }

    @Test
    fun thereAreNoMoreViasThanAllowed() {
        val result = crossing.route(AutoRouteOptions(mostVias = 2))
        assertTrue(result.vias <= 2, "${result.vias} vias")
        crossing.assertSound(result.board, gaps = result.open.size)
    }

    @Test
    fun aNetWithNoWayStaysOpen() {
        val wall = listOf(15 to 5, 25 to 5, 25 to 15, 15 to 15, 15 to 5).zipWithNext().joinToString("") { (a, b) ->
            listOf("F.Cu", "B.Cu").joinToString("") { track(a, b, it, "W", " (locked yes)") }
        }
        val book = book(wall + pad("A", 20, 10) + pad("A", 35, 10) + pad("B", 5, 20) + pad("B", 35, 20))
        val result = book.route(AutoRouteOptions(nets = setOf(book.net("A"), book.net("B"))))
        assertEquals(listOf(book.net("A") to OpenJoint.Reason.IMPOSSIBLE), result.open.map { it.net to it.reason })
        assertTrue(!result.isComplete && result.isKnownImpossible)
        val ends = result.open.single().let { listOf(it.from, it.to) }.map { book.facts.view[it.item] }
        assertTrue(ends.all { it is PadItem && it.net == book.net("A") }, "$ends")
        // The two sides of the wall are not joined either.
        book.assertSound(result.board, gaps = 2)
    }

    @Test
    fun nothingIsTriedForWhatIsNotOnTheBoard() {
        // The pad beyond the edge is between the others, which are joined past it.
        val pads = pad("A", 5, 10) + pad("A", 20, -5) + pad("A", 35, 10) + pad("B", 5, 20) + pad("B", 35, 20)
        val book = book(pads)
        val stages = ArrayList<AutoRouteStatus>()
        val result = AutoRouter(book, random = Random(1)) { stages += it }.run()
        assertEquals(3, result.wanted)
        assertEquals(listOf(book.net("A") to OpenJoint.Reason.OUT_OF_BOARD), result.open.map { it.net to it.reason })
        assertTrue(result.isKnownImpossible && result.faults.isEmpty())
        assertTrue(stages.count { it.stage == AutoRouteStatus.Stage.REPAIRING } <= 1, "$stages")
        book.assertSound(result.board, gaps = 1)
    }

    @Test
    fun nothingIsTriedForWhatTakesAViaWhereThereCanBeNone() {
        // The pads of A are on the back, where no tracks may be. One of B is there too, and the other two are joined past it.
        val pads = backPad("A", 5, 10) + backPad("A", 35, 10) + pad("B", 5, 15) + backPad("B", 15, 15) + pad("B", 35, 15)
        val book = book(pads + pad("C", 5, 20) + pad("C", 35, 20))
        val front = book.triedOnce(AutoRouteOptions(layers = LayerSet.of(Layer.FRONT_COPPER), mostVias = 0))
        assertEquals(listOf("A", "B").map { book.net(it) }, front.open.map { it.net })
        val both = book.triedOnce(AutoRouteOptions(mostVias = 0))
        assertEquals(listOf(book.net("B")), both.open.map { it.net })
        assertTrue((front.open + both.open).all { it.reason == OpenJoint.Reason.TOO_MANY_VIAS })
        assertTrue(!front.isComplete && !both.isComplete)
        assertTrue(book.route().isComplete)
    }

    /** What comes of a run in which nothing may be repaired. */
    private fun RuleBook.triedOnce(options: AutoRouteOptions): AutoRouteResult {
        val stages = ArrayList<AutoRouteStatus.Stage>()
        val result = AutoRouter(this, options, random = Random(1)) { stages += it.stage }.run()
        assertTrue(stages.count { it == AutoRouteStatus.Stage.REPAIRING } <= 1, "$stages")
        return result
    }

    @Test
    fun whatOnlyFindsNoWayIsNotCalledImpossible() {
        // There is room for one of the three on each layer, whichever it is.
        val names = listOf("A", "B", "C")
        val pads = names.withIndex().joinToString("") { (i, name) -> pad(name, 17, 8 + 4 * i) + pad(name, 23, 8 + 4 * i) }
        val book = book(wall(opening = 0.65) + pads)
        val result = book.route(AutoRouteOptions(nets = names.mapTo(HashSet()) { book.net(it) }))
        assertEquals(listOf(OpenJoint.Reason.NO_ROOM), result.open.map { it.reason })
        assertTrue(!result.isComplete && !result.isKnownImpossible)
        assertTrue(crossing.route().isComplete)
    }

    @Test
    fun rulesOfAnAreaHoldThere() {
        // The gap in the wall is too narrow for the usual clearance of 0.2 mm on both sides of a track.
        val kept = "(keepout (tracks allowed) (vias allowed) (pads allowed) (copperpour allowed) (footprints allowed))"
        val area = "(zone (net 0) (net_name \"\") (layers \"F.Cu\" \"B.Cu\") (name \"tight\") (hatch edge 0.5) $kept " +
            "(polygon (pts (xy 17 9) (xy 23 9) (xy 23 15) (xy 17 15))))"
        val items = wall(opening = 0.5) + area + pad("A", 5, 10) + pad("A", 35, 10)
        val rule = "(rule near (condition \"A.intersectsArea('tight')\") (constraint clearance (min 0.1mm)))"
        val strict = book(items)
        val lenient = book(items, rule)
        assertEquals(1, strict.route(AutoRouteOptions(nets = setOf(strict.net("A")))).open.size)
        val result = lenient.route(AutoRouteOptions(nets = setOf(lenient.net("A"))))
        assertEquals(emptyList(), result.open)
        // The four pieces of the wall are not joined.
        lenient.assertSound(result.board, gaps = 3)
    }

    @Test
    fun tracksKeepOffTheEdgeWhereRulesDoNotAskForIt() {
        // The shortest way goes along the cut-out.
        val items = cutout(15.0, 5.0, 25.0, 20.0) + pad("A", 10, 10) + pad("A", 30, 10) + pad("B", 10, 12) + pad("B", 30, 12)
        for (edge in listOf(0, -10_000)) {
            val book = book(items, edge = edge)
            val result = book.route()
            assertTrue(result.isComplete)
            for (track in result.board.all<TrackSegment>()) {
                val copper = Box.ofCorners(track.start, track.end).inflated(track.width / 2)
                val line = Segment(track.start, track.end)
                val corners = listOf(15 to 5, 25 to 5, 15 to 20, 25 to 20).map { (x, y) -> Point(x * MM, y * MM) }
                assertTrue(corners.all { line.nearestPoint(it).distanceTo(it) >= 300_000 + track.width / 2 }, "$track")
                assertTrue(copper in Box(0, 0, 40 * MM, 25 * MM).inflated(-300_000), "$track")
            }
        }
    }

    @Test
    fun tracksGoNearTheEdgeWhereThereIsNoOtherWay() {
        // Two bridges of half a millimetre are left beside the cut-out.
        val items = cutout(15.0, 0.5, 25.0, 24.5) + pad("A", 10, 10) + pad("A", 30, 10)
        val book = book(items, edge = 0)
        val result = book.route()
        assertEquals(emptyList(), result.open)
        book.assertSound(result.board, gaps = 0)
        assertEquals(1, book(items).route().open.size)
    }

    @Test
    fun viasThatAreThereAreUsed() {
        val wall = track(20 to 1, 20 to 24, "F.Cu", "W", " (locked yes)")
        val vias = listOf(12, 28).joinToString("") { x ->
            "(via (at $x 18) (size 0.6) (drill 0.3) (layers \"F.Cu\" \"B.Cu\") (net \"A\"))"
        }
        val book = book(wall + vias + pad("A", 10, 10) + pad("A", 30, 10))
        val result = book.route(AutoRouteOptions(nets = setOf(book.net("A"))))
        assertEquals(emptyList(), result.open)
        assertEquals(0, result.vias)
        book.assertSound(result.board, gaps = 0)
    }

    @Test
    fun netsMakeWayToSaveVias() {
        // Rows and columns of pads on one side: each column can go under all rows with one via for each of its pads.
        val rows = (0 until 4).joinToString("") { y -> (0 until 6).joinToString("") { x -> pad("R$y", 4 + 6 * x, 4 + 5 * y) } }
        val columns = (0 until 6).joinToString("") { x -> (0 until 4).joinToString("") { y -> pad("C$x", 6 + 6 * x, 6 + 5 * y) } }
        val book = book(rows + columns)
        val result = book.route()
        assertTrue(result.isComplete)
        assertTrue(result.vias <= 24, "${result.vias} vias")
        book.assertSound(result.board, gaps = 0)
    }

    @Test
    fun theSameSeedGivesTheSameBoard() {
        val (first, second) = List(2) { crossing.route().board }
        assertEquals(first.all<TrackSegment>(), second.all<TrackSegment>())
        assertEquals(first.all<Via>(), second.all<Via>())
    }

    @Test
    fun theNumbersOfNetsDoNotMatter() {
        // As after a design is saved and opened again, the nets have other numbers, but nothing else is different.
        val pads = (0 until 6).map { "N$it" to pad("N$it", 5, 5 + 3 * it) + pad("N$it", 35, 20 - 3 * it) }
        val (first, second) = listOf(pads, pads.reversed()).map { all ->
            val book =
                book(
                    all.withIndex().joinToString("") { (i, net) ->
                        "(net ${i + 1} \"${net.first}\")"
                    } + pads.joinToString("") { it.second },
                )
            book to book.route().board
        }
        assertNotEquals(first.first.net("N0"), second.first.net("N0"))
        fun tracks(of: Pair<RuleBook, Board>) =
            of.second.all<TrackSegment>().mapTo(HashSet()) { Triple(of.second.nets.name(it.net), it.layer, setOf(it.start, it.end)) }
        assertEquals(tracks(first), tracks(second))
    }

    @Test
    fun tracksKeepAwayFromTheEdgeWhereThereIsRoom() {
        // The shortest way goes right round the end of the slot.
        val slot = cutout(18.0, -1.0, 20.0, 12.0)
        val book = book(slot + pad("A", 10, 5) + pad("A", 28, 5), edge = 200_000)
        val board = book.route().board
        book.assertSound(board, gaps = 0)
        val end = Segment(18 * MM, 12 * MM, 20 * MM, 12 * MM)
        val gap = board.all<TrackSegment>().minOf { (it.shape.squaredDistanceTo(end)).let(::squareRootFloor) - it.width / 2 }
        assertTrue(gap > 500_000, "$gap")
    }

    @Test
    fun tracksKeepAwayFromPadsWhereThereIsRoom() {
        val book = book(pad("A", 5, 12) + pad("A", 35, 12) + pad("B", 20, 13))
        val board = book.route(AutoRouteOptions(layers = LayerSet.of(Layer.FRONT_COPPER))).board
        book.assertSound(board, gaps = 0)
        val edge = Segment(Point(19_500_000, 12_500_000), Point(20_500_000, 12_500_000))
        val gap = board.all<TrackSegment>().minOf { squareRootFloor(it.shape.squaredDistanceTo(edge)) - it.width / 2 }
        assertTrue(gap > 300_000, "$gap")
    }

    @Test
    fun viasStayOutOfPads() {
        // The pads are large enough to have vias in them, and the way on the front is shut.
        val pads = pad("A", 10, 12, size = 3.0) + pad("A", 30, 12, size = 3.0)
        val book = book(track(20 to 1, 20 to 24, "F.Cu", "W", " (locked yes)") + pads)
        val board = book.route().board
        book.assertSound(board, gaps = 0)
        val vias = board.all<Via>()
        assertEquals(2, vias.size)
        for (via in vias) {
            val gap = listOf(10, 30).minOf { x -> maxOf(abs(via.at.x - x * MM), abs(via.at.y - 12 * MM)) } - 1_500_000 - via.drill / 2
            assertTrue(gap > 0, "$gap")
        }
    }

    @Test
    fun aStoppedRunSaysWhatIsOpen() {
        val result = crossing.route(stop = StopSign { true })
        assertEquals(List(6) { OpenJoint.Reason.STOPPED }, result.open.map { it.reason })
        assertEquals(crossing.facts.board.all<Track>(), result.board.all<Track>())
    }

    @Test
    fun oldTracksStayUnlessTheyMayBeMoved() {
        // It cuts the board in two on both layers.
        val old = listOf("F.Cu", "B.Cu").joinToString("") { track(20 to 1, 20 to 24, it, "OLD") }
        val book = book(old + pad("OLD", 20, 1) + pad("OLD", 20, 24) + pad("A", 5, 10) + pad("A", 35, 10))
        val kept = book.route()
        assertEquals(1, kept.open.size)
        assertTrue(kept.board.all<Track>().containsAll(book.facts.board.all<Track>()))
        val moved = book.route(AutoRouteOptions(movesOld = true))
        assertEquals(emptyList(), moved.open)
        book.assertSound(moved.board, gaps = 0)
    }

    @Test
    fun aPairIsLaidSideBySide() {
        val ends = listOf(5, 35).joinToString("") { x -> pad("USB_P", x, 10, size = 0.4) + pad("USB_N", x, 11, size = 0.4) }
        val book = book(ends)
        val result = book.route()
        assertEquals(emptyList(), result.open)
        book.assertSound(result.board, gaps = 0)
        val (first, second) = listOf("USB_P", "USB_N").map { name ->
            result.board.all<TrackSegment>().filter { it.net == book.net(name) }.maxBy { it.start.distanceTo(it.end) }
        }
        assertEquals(first.start.y, first.end.y)
        assertEquals(second.start.y, second.end.y)
        assertTrue(second.start.y - first.start.y in 1 until MM, "$first $second")
    }

    @Test
    fun padsAreJoinedToTheirZone() {
        val outline = "(polygon (pts (xy 0.5 0.5) (xy 39.5 0.5) (xy 39.5 24.5) (xy 0.5 24.5)))"
        val zone = "(zone (net \"GND\") (layer \"B.Cu\") (hatch edge 0.5) (connect_pads (clearance 0.2)) (min_thickness 0.25) " +
            "(fill yes (thermal_gap 0.5) (thermal_bridge_width 0.5)) $outline)"
        val pads = (0 until 5).joinToString("") { pad("GND", 6 + 7 * it, 6) + pad("S", 6 + 7 * it, 12) }
        // A zone that no pad is in would not be filled.
        val hole = "(footprint \"H\" (layer \"F.Cu\") (at 20 20) (pad \"1\" thru_hole circle (at 0 0) (size 2 2) (drill 1) " +
            "(layers \"*.Cu\" \"*.Mask\") (net \"GND\")))"
        val book = book(zone + hole + pads).filled()
        val result = book.route(AutoRouteOptions(aim = AutoRouteOptions.Aim.SHORTER_TRACKS))
        assertEquals(emptyList(), result.open)
        assertTrue(result.vias > 0)
        book.assertSound(result.board, gaps = 0)
    }

    @Test
    fun noTrackEndsOnATeardropOfBefore() {
        // It was made for a track that is not there any more, and goes on well beyond its pad.
        val outline = "(polygon (pts (xy 5 11.8) (xy 5 12.2) (xy 15 12.1) (xy 15 11.9)))"
        val old = "(zone (net \"A\") (layer \"F.Cu\") (hatch edge 0.5) (priority 30000) (attr (teardrop (type padvia))) " +
            "(connect_pads yes (clearance 0)) (min_thickness 0.0254) (fill yes) $outline)"
        val pads = (pad("A", 5, 12) + pad("A", 35, 12)).replace("(net ", "(teardrops (enabled yes)) (net ")
        val book = book(old + pads).filled()
        assertEquals(1, book.facts.board.all<Zone>().count { it.teardrop != null })
        val board = book.route().board
        val bare = board.edited { board.items.forEach { handle, item -> if (item is Zone) remove(handle) } }
        assertEquals(0, facts(bare).connectivity.value.gapCount)
        val teardrops = board.all<Zone>()
        assertEquals(2, teardrops.size)
        assertTrue(teardrops.all { it.teardrop != null && it.outline!!.outline.box.width < 3 * MM }, "They are made anew")
        book.assertSound(board, gaps = 0)
    }

    @Test
    fun rulesOfTheUserAreKept() {
        val rule = "(rule wide (condition \"A.NetName == 'N0'\") " +
            "(constraint clearance (min 1.5mm)) (constraint track_width (min 0.5mm) (opt 0.6mm)))"
        val book = book((0 until 3).joinToString("") { pad("N$it", 5, 5 + 5 * it) + pad("N$it", 35, 15 - 5 * it) }, rule)
        val result = book.route()
        assertEquals(emptyList(), result.open)
        assertTrue(result.board.all<Track>().filter { it.net == book.net("N0") }.all { it.width == 600_000 })
        book.assertSound(result.board, gaps = 0)
    }

    @Test
    fun tracksGetAsLongAsRulesWantThem() {
        val rule = "(rule long (condition \"A.NetName == 'A'\") (constraint length (min 45mm) (max 46mm)))"
        val book = book(pad("A", 5, 10) + pad("A", 35, 10) + pad("B", 5, 12) + pad("B", 35, 12), rule)
        val result = book.route()
        assertEquals(emptyList(), result.faults.map { it.text })
        assertTrue(result.isComplete)
        book.assertSound(result.board, gaps = 0)
    }

    @Test
    fun tracksThatBelongTogetherGetEquallyLong() {
        val book = book(pad("A", 5, 5) + pad("A", 35, 5) + pad("B", 5, 12) + pad("B", 25, 12), "(rule same (constraint skew (max 0.5mm)))")
        val result = book.route()
        assertEquals(emptyList(), result.faults.map { it.text })
        val lengths = listOf("A", "B").map { name ->
            result.board.all<TrackSegment>().filter { it.net == book.net(name) }.sumOf { it.start.distanceTo(it.end).toDouble() }
        }
        assertTrue(lengths.all { it in 29.0 * MM..32.0 * MM }, "$lengths")
    }

    @Test
    fun aBoardThatBreaksARuleIsNotComplete() {
        // Its ends are farther apart than the track may be long.
        val book = book(pad("A", 5, 10) + pad("A", 35, 10), "(rule short (constraint length (max 20mm)))")
        val result = book.route()
        assertEquals(emptyList(), result.open)
        assertEquals(listOf(BoardCheck.LENGTH), result.faults.map { it.check })
        assertTrue(!result.isComplete)
    }

    @Test
    fun tracksThatGoTheSameWayMakeABundle() {
        val names = listOf("A", "B", "C")
        val book = book(names.withIndex().joinToString("") { (i, name) -> pad(name, 3, 9 + 2 * i) + pad(name, 37, 9 + 2 * i) })
        val result = book.route()
        book.assertSound(result.board, gaps = 0)
        // Side by side they are as near to each other as rules allow, middle to middle.
        val nearest = names.zipWithNext { a, b ->
            fun long(name: String) = result.board.all<TrackSegment>().filter { it.net == book.net(name) }
                .maxBy { it.start.distanceTo(it.end) }
            assertEquals(long(a).start.y, long(a).end.y)
            abs(long(a).start.y - long(b).start.y) - long(a).width
        }
        assertEquals(listOf(200_000, 200_000), nearest)
    }

    @Test
    fun theListenerSeesTracksAsTheyAreFound() {
        val heard = ArrayList<AutoRouteStatus>()
        val result = AutoRouter(crossing, random = Random(1), listener = { heard += it }).run()
        val laying = heard.filter { it.stage == AutoRouteStatus.Stage.ROUTING && it.board.all<Track>().any() }
        // One while the ways are looked for, and one once they are found.
        assertTrue(laying.size > 1)
        crossing.assertSound(laying.first().board, gaps = laying.first().open)
        assertEquals(crossing.route().board.all<Track>().size, result.board.all<Track>().size)
    }

    @Test
    fun theListenerHearsHowFarItIs() {
        val heard = ArrayList<AutoRouteStatus>()
        AutoRouter(crossing, random = Random(1), listener = { heard += it }).run()
        assertEquals(6, heard.first().open)
        assertEquals(0, heard.last().open)
        assertEquals(AutoRouteStatus.Stage.entries, heard.map { it.stage }.distinct())
    }

    private val TrackSegment.shape: Segment get() = Segment(start, end)

    private fun RuleBook.route(options: AutoRouteOptions = AutoRouteOptions(), stop: StopSign = StopSign.NEVER): AutoRouteResult =
        AutoRouter(this, options, stop, Random(1)).run()

    private fun RuleBook.net(name: String): Int = facts.board.nets.find(name)!!

    private fun RuleBook.filled(): RuleBook = after(ZoneFiller(this).fill().board)

    /** Checks the whole [board] anew, with nothing known from the work. */
    private fun RuleBook.assertSound(board: Board, gaps: Int) {
        val fresh = RuleBook(facts(board), settings, userRules).filled()
        val known = faults(this).mapTo(HashSet()) { it.check to it.ids.toSet() }
        assertEquals(
            emptyList(),
            faults(fresh).filter {
                it.check to it.ids.toSet() !in known
            }.map { "${it.check} ${it.text} at ${it.at}" },
        )
        assertEquals(gaps, fresh.facts.connectivity.value.gapCount)
    }

    private fun faults(book: RuleBook): List<Violation> = BoardReport.of(book).violations.filter { it.check != BoardCheck.UNCONNECTED }

    private fun facts(board: Board) = BoardFacts(BoardView(BoardTexts(board, StillWorld)), NetClasses())

    private fun book(items: String, rules: String = "", edge: Int = 500_000): RuleBook {
        val layers = "(0 \"F.Cu\" signal) (2 \"B.Cu\" signal) (1 \"F.Mask\" user) (3 \"B.Mask\" user) (25 \"Edge.Cuts\" user)"
        val outline = "(gr_rect (start 0 0) (end 40 25) (stroke (width 0.1) (type solid)) (fill no) (layer \"Edge.Cuts\"))"
        val text = "(kicad_pcb (version 20261217) (generator \"test\") (layers $layers) $outline $items)"
        val facts = facts(readBoard(text.encodeToByteArray()).value)
        val user = if (rules.isEmpty()) emptyList() else RuleFile.read("(version 1) $rules", facts::layers).rules
        val settings = RuleSettings()
        return RuleBook(facts, settings.copy(least = settings.least.copy(edgeClearance = edge)), user)
    }

    /** A hole in the board, by two of its corners. */
    private fun cutout(left: Double, top: Double, right: Double, bottom: Double): String =
        "(gr_rect (start $left $top) (end $right $bottom) (stroke (width 0.1) (type solid)) (fill no) (layer \"Edge.Cuts\"))"

    private fun pad(net: String, x: Int, y: Int, size: Double = 1.0): String = "(footprint \"P\" (layer \"F.Cu\") (at $x $y) (attr smd) " +
        "(pad \"1\" smd rect (at 0 0) (size $size $size) (layers \"F.Cu\" \"F.Mask\") (net \"$net\")))"

    private fun backPad(net: String, x: Int, y: Int): String = pad(net, x, y).replace("F.", "B.")

    /** Locked tracks from top to bottom of both layers, but for an [opening] in the middle of so many millimetres. */
    private fun wall(opening: Double): String = listOf("F.Cu", "B.Cu").joinToString("") { layer ->
        val half = (opening + 0.2) / 2
        listOf(1.0 to 12 - half, 12 + half to 24.0).joinToString("") { (from, to) ->
            "(segment (start 20 $from) (end 20 $to) (width 0.2) (locked yes) (layer \"$layer\") (net \"W\"))"
        }
    }

    private fun track(from: Pair<Int, Int>, to: Pair<Int, Int>, layer: String, net: String, more: String = ""): String =
        "(segment (start ${from.first} ${from.second}) (end ${to.first} ${to.second}) (width 0.2)$more (layer \"$layer\") (net \"$net\"))"

    private object StillWorld : Surroundings {
        override fun now(): Long = 0

        override fun clockOffset(time: Long): Int = 0

        override fun random(): Double = 0.5
    }

    private companion object {
        const val MM = 1_000_000
    }
}
