package dittotrace.board.zones.teardrops

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Footprint
import dittotrace.board.TeardropStyle
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.zones.FINE
import dittotrace.board.zones.Filled
import dittotrace.board.zones.MM
import dittotrace.board.zones.kicadBook
import dittotrace.files.length
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.all
import dittotrace.geometry.inflate
import dittotrace.geometry.intersect
import dittotrace.geometry.isNotEmpty
import dittotrace.geometry.outline
import dittotrace.geometry.subtract
import dittotrace.geometry.toList
import dittotrace.model.Layer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The boards of KiCad's tests for teardrops, which were the reports of its users. */
class TeardropsTest {
    @Test
    fun aBoardWithArcsKeepsItsTeardropsWhenZonesAreFilled() {
        assertEquals(5, Filled(kicadBook("teardrop_issue_JPC2")).board.teardrops().size)
    }

    @Test
    fun curvesDoNotCutThroughRoundedCorners() {
        for (name in listOf("issue19405_roundrect_teardrop", "oval_teardrop", "large_circle_teardrop")) {
            val outlines = remade(name).outlines()
            assertTrue(outlines.isNotEmpty(), name)
            for (outline in outlines) assertTrue(outline.dents() <= 5, "$name has a teardrop with ${outline.dents()} dents")
        }
    }

    @Test
    fun theCornersAtALargeCircleAreOnItsEdge() {
        val book = kicadBook("large_circle_teardrop")
        val pad = book.pads().first { it.placed.size(Layer.FRONT_COPPER).let { size -> size.x == size.y } }
        val radius = pad.placed.size(Layer.FRONT_COPPER).x / 2.0
        for (outline in Teardrops(book).remade().outlines()) {
            val corners = outline.points.toList().filter { (it - pad.placed.at).length > radius * 0.9 }
            assertTrue(corners.any { (it - pad.placed.at).length < radius + 5 * FINE })
        }
    }

    @Test
    fun aTeardropFollowsItsTrack() {
        val book = kicadBook("teardrop_spike")
        val board = Teardrops(book).remade()
        val teardrops = board.teardrops().filter { it.isOnCopper }
        assertTrue(teardrops.isNotEmpty())
        for (zone in teardrops) {
            val layer = zone.layers.first()
            val corridor = PolygonSet()
            book.pads().filter { it.net == zone.net && layer in it.layers }
                .forEach { corridor.add(it.placed.area(layer, 0, FINE, ErrorSide.OUTSIDE)) }
            book.tracks().filter { it.net == zone.net && it.item.layer == layer }
                .forEach { checkNotNull(it.shape(layer)).addTo(corridor, FINE, ErrorSide.OUTSIDE) }
            corridor.inflate(127_000, CornerStyle.ROUNDED, FINE)
            val outside = zone.area().also { it.subtract(corridor) }
            assertTrue(outside.area <= zone.area().area * 0.02, "${outside.area} of ${zone.area().area} lies apart")
        }
    }

    @Test
    fun aCustomPadIsJoinedWhereTheTrackEntersIt() {
        val board = remade("teardrop_custom_pad_anchor")
        val pads = kicadBook("teardrop_custom_pad_anchor").pads()
        val reach = pads.maxOf { pad -> pad.placed.size(Layer.FRONT_COPPER).let { max(it.x, it.y) } }
        assertEquals(2, board.teardrops().size)
        for (p in board.outlines().flatMap { it.points.toList() }) {
            val nearest = board.all<Track>().minOf { sqrt(Segment(it.start, it.end).squaredDistanceTo(p).toDouble()) }
            assertTrue(nearest <= max(reach, MM), "$p is $nearest from all tracks")
        }
    }

    @Test
    fun theWideEndOfATeardropOnAnArcIsOnTheTrack() {
        val book = kicadBook("teardrop_arc_anchor")
        val pad = book.pads().first().placed.at
        val outlines = Teardrops(book).remade().outlines()
        assertEquals(1, outlines.size)
        val start = outlines.single().let { line -> (0 until line.segmentCount).map { i -> line.segment(i) } }
            .filter { it.length >= 2 * FINE }
            .maxBy { ((it.a + it.b) / 2 - pad).squaredLength }
        val tracks = book.tracks()
        for (p in listOf(start.a, start.b)) assertTrue(tracks.any { it.covers(p) }, "$p is off the track")
    }

    @Test
    fun aTrackBesideTheMiddleOfAPadHasATeardropToBothSides() {
        val outlines = remade("off_center_teardrop").outlines()
        assertTrue(outlines.isNotEmpty())
        for (outline in outlines) {
            val above = 99 * MM - outline.box.top
            val below = outline.box.bottom - 99 * MM
            assertTrue(min(above, below) > 0.7 * max(above, below), "$above above and $below below")
        }
    }

    @Test
    fun aTeardropOnALongPadStaysInIt() {
        val book = kicadBook("teardrop_elongated_pad")
        val pad = book.pads().first { it.item.number == "7" }.placed
        val copper = pad.area(Layer.BACK_COPPER, FINE, FINE, ErrorSide.OUTSIDE)
        val track = Point(136_450_000, 99_160_000)
        val outlines = Teardrops(book).remade().outlines()
        assertTrue(outlines.isNotEmpty())
        for (p in outlines.flatMap { it.points.toList() }) {
            if ((p - pad.at).squaredLength < (p - track).squaredLength) assertTrue(copper.contains(p, 0), "$p is off the pad")
        }
    }

    @Test
    fun aTeardropAlongTwoTracksDoesNotCrossItself() {
        for (name in listOf("two_segment_teardrop", "teardrop_multi_inside_via")) {
            for (isCurved in listOf(true, false)) {
                val outlines = remade(name) { it.copy(isCurved = isCurved) }.outlines()
                assertTrue(outlines.isNotEmpty())
                for (outline in outlines) assertTrue(!outline.crossesItself(), "$name, curved: $isCurved")
            }
        }
    }

    @Test
    fun aTrackThatOnlyGrazesAViaHasNoTeardrop() {
        for (isCurved in listOf(true, false)) {
            assertEquals(0, remade("teardrop_offcenter_two_segment") { it.copy(isCurved = isCurved) }.teardrops().size)
        }
    }

    @Test
    fun aShortTrackBetweenAPadAndAViaWidensAtThePad() {
        for (name in listOf("teardrop_close_via", "teardrop_close_via_rotated_pad")) {
            for (isCurved in listOf(true, false)) {
                val book = kicadBook(name) { board -> board.withTeardrops { it.copy(isCurved = isCurved) } }
                val pad = book.pads().first().placed.at
                assertTrue(Teardrops(book).remade().teardrops().any { it.area().contains(pad, 0) }, "$name, curved: $isCurved")
            }
        }
    }

    @Test
    fun aPadThatAZoneJoinsHasNoTeardrops() {
        val filled = Filled(kicadBook("teardrop_qfn_thermal_pad_zone")).board
        val book = kicadBook("teardrop_qfn_thermal_pad_zone") { filled }
        val pad = book.pads().single { pad ->
            pad.footprint?.reference == "U2" && pad.item.number == "33" &&
                pad.placed.size(Layer.FRONT_COPPER).x > 3 * MM
        }
        val copper = pad.placed.area(Layer.FRONT_COPPER, 0, FINE, ErrorSide.INSIDE)
        for (zone in Teardrops(book).remade().teardrops()) {
            if (Layer.FRONT_COPPER in zone.layers) assertTrue(zone.area().also { it.intersect(copper) }.isEmpty())
        }
    }

    @Test
    fun teardropsDoNotDependOnAnEarlierFill() {
        fun outlines(board: Board) = board.teardrops().filter { it.isOnCopper }.map { it.area().outline(0).points.toList() }.toSet()
        val fromEmpty = outlines(Teardrops(kicadBook("teardrop_qfn_thermal_pad_zone")).filled().board)
        val filled = Filled(kicadBook("teardrop_qfn_thermal_pad_zone")).board
        val again = outlines(Teardrops(kicadBook("teardrop_qfn_thermal_pad_zone") { filled }).filled().board)
        assertTrue(again.isNotEmpty())
        assertEquals(again, fromEmpty)
    }

    @Test
    fun teardropsDoNotDependOnTheOrderOfTheTracks() {
        fun outlines(board: Board) = board.teardrops().associate { it.id to it.area().outline(0).points.toList() }
        val book = kicadBook("issue11814", "kicad_pro", "kicad_dru")
        val turned = kicadBook("issue11814", "kicad_pro", "kicad_dru") { board ->
            val tracks = ArrayList<Pair<Int, BoardItem>>()
            board.items.forEach { handle, item -> if (item is Track || item is Via) tracks += handle to item }
            board.edited {
                tracks.forEach { remove(it.first) }
                tracks.asReversed().forEach { add(it.second) }
            }
        }
        val before = outlines(Teardrops(book).remade())
        assertTrue(before.isNotEmpty())
        assertEquals(before, outlines(Teardrops(turned).remade()))
    }

    @Test
    fun aPictureOnCopperIsNoObstacle() {
        assertTrue(Teardrops(kicadBook("issue25955/issue25955", "kicad_pro")).remade().teardrops().isNotEmpty())
    }

    @Test
    fun anEditThatTouchesATrackKeepsTeardropsAndOneOfABoardWithoutThemMakesNone() {
        val book = kicadBook("teardrop_spike")
        val made = book.after(Teardrops(book).remade())
        val joined = made.tracks().first { track ->
            made.facts.connectivity.value.joinedTo(track.key).any { made.facts.view[it].let { end -> end is PadItem || end is ViaItem } }
        }
        val touched = made.after(made.facts.board.edited { set(joined.key.handle, joined.item.moved()) })
        assertTrue(Teardrops(touched).updated(made.facts).teardrops().isNotEmpty())

        val plain = made.facts.board.withTeardrops { it.copy(isOn = false) }.withoutTeardrops()
        val before = made.after(plain)
        val after = before.after(plain.edited { set(joined.key.handle, joined.item.moved()) })
        assertTrue(!Teardrops(after).areUsed)
        assertEquals(0, Teardrops(after).updated(before.facts).teardrops().size)
    }

    private fun remade(name: String, change: (TeardropStyle) -> TeardropStyle = { it }) =
        Teardrops(kicadBook(name) { it.withTeardrops(change) }).remade()

    private fun RuleBook.pads(): List<PadItem> = ArrayList<PadItem>().also { all -> facts.view.forEach { if (it is PadItem) all += it } }

    private fun RuleBook.tracks(): List<TrackItem> = ArrayList<TrackItem>().also { all ->
        facts.view.forEach {
            if (it is TrackItem) {
                all +=
                    it
            }
        }
    }
}

internal fun Board.teardrops(): List<Zone> = all<Zone>().filter { it.teardrop != null }

internal fun Track.moved(): Track = Point(1000, 0).let { step ->
    when (this) {
        is TrackSegment -> copy(start = start + step, end = end + step)
        is TrackArc -> copy(start = start + step, mid = mid + step, end = end + step)
    }
}

internal fun Board.withoutTeardrops(): Board = edited {
    items.forEach { handle, item -> if (item is Zone && item.teardrop != null) remove(handle) }
}

/** The board with another style for the teardrops of all its pads and vias. */
internal fun Board.withTeardrops(change: (TeardropStyle) -> TeardropStyle): Board = edited {
    items.forEach { handle, item ->
        when (item) {
            is Via -> set(handle, item.copy(teardrops = change(item.teardrops)))
            is Footprint -> set(handle, item.copy(pads = item.pads.map { it.copy(teardrops = change(it.teardrops)) }))
            else -> Unit
        }
    }
}

internal fun Zone.area(): PolygonSet = PolygonSet(assertNotNull(outline).outline.copy())

internal fun Board.outlines(): List<Polyline> = teardrops().map { it.area().outline(0) }

private fun Polyline.dents(): Int = points.toList().let { all ->
    all.indices.count { i ->
        val before = all[i] - all[(i + all.size - 1) % all.size]
        val after = all[(i + 1) % all.size] - all[i]
        before.cross(after) < -1000
    }
}

private fun Polyline.crossesItself(): Boolean = (0 until segmentCount).any { i ->
    (i + 2 until segmentCount).any { j -> !(i == 0 && j == segmentCount - 1) && segment(i).crossing(segment(j)) != null }
}
