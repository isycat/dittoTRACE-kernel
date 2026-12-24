package dittotrace.routing

import dittotrace.board.project.openBoard
import dittotrace.board.view.PadItem
import dittotrace.board.view.TrackItem
import dittotrace.geometry.CornerMode
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.testkit.kicadFile
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TunerTest {
    private fun router(name: String): Router = Router(
        assertNotNull(
            openBoard("qa/data/pcbnew/$name.kicad_pcb", StillWorld) { path ->
                runCatching { kicadFile(path) }.getOrNull()
            },
        ).rules,
        random = Random(1),
    )

    private fun Router.tracks(): List<TrackItem> = buildList { book.facts.view.forEach { if (it is TrackItem) add(it) } }

    /** Starts to tune the middle of [track], from a tenth of it on, and gives the end of that. */
    private fun Router.start(track: TrackItem, mode: TuneMode, settings: MeanderSettings): Point? {
        val reach = (track.item.end - track.item.start) / 10
        val refusal = startTuning(track.item.start + reach, itemOf(track), mode, settings)
        return if (refusal == null) track.item.end - reach else null
    }

    private fun Router.isClear(line: Line): Boolean {
        val own = assertNotNull(tuning).world
        return own.firstObstacle(line) == null
    }

    @Test
    fun usualSettings() {
        val settings = MeanderSettings()
        assertTrue(settings.isRounded)
        assertEquals(80, settings.cornerPercent)
        assertEquals(600_000, settings.spacing)
        assertTrue(settings.leastAmplitude > 0)
    }

    @Test
    fun targetsAreMetWithin() {
        assertEquals(TuneTarget(5, 6, 10), TuneTarget(5, 8, 10).within(TuneTarget(3, 6, 12)))
        assertEquals(TuneTarget(5, 8, 10), TuneTarget.OPEN.within(TuneTarget(5, 8, 10)))
        assertEquals(TuneTarget(0, 2, 4), TuneTarget(5, 8, 10).without(6))
        assertEquals(TuneTarget(1_000, 1_000, 101_000), TuneTarget.of(RoutingLimits(least = 1_000)))
    }

    @Test
    fun tracksGetTheLengthTheyAreToHave() {
        val router = router("issue23550/issue23550")
        var tuned = 0
        for (track in router.tracks().filter { it.item.start.distanceTo(it.item.end) > 4e6 }.take(12)) {
            val end = router.start(track, TuneMode.TRACK, MeanderSettings()) ?: continue
            val tuning = assertNotNull(router.tuning)
            if (!router.isClear(tuning.traces.single())) continue
            val before = tuning.result.length
            for (style in listOf(true, false)) {
                tuning.settings = MeanderSettings(length = TuneTarget.of(before + 1_000_000), isRounded = style, isSingleSided = style)
                assertTrue(router.move(end))
                if (tuning.result.fit != TuneResult.Fit.TUNED) continue
                tuned++
                assertTrue(abs(tuning.result.length - before - 1_000_000) <= 100_000)
                assertTrue(tuning.hasTurns)
                assertTrue(router.isClear(tuning.traces.single()))
            }
        }
        assertTrue(tuned > 2, "$tuned")
    }

    @Test
    fun aTunedTrackIsPutOnTheBoard() {
        val router = router("issue23550/issue23550")
        val track = router.tracks().maxBy { it.item.start.distanceTo(it.item.end) }
        val end = assertNotNull(router.start(track, TuneMode.TRACK, MeanderSettings()))
        val before = assertNotNull(router.tuning).result.length
        assertNotNull(router.tuning).settings = MeanderSettings(length = TuneTarget.of(before + 2_000_000))
        router.move(end)
        val wanted = assertNotNull(router.tuning).result.length
        assertNotEquals(before, wanted)
        assertTrue(router.fix(end))
        router.commit()
        val added = router.tracks().first { it.item.net == track.item.net }
        assertNull(router.startTuning(added.item.start, router.itemOf(added), TuneMode.TRACK, MeanderSettings()))
        assertTrue(abs(wanted - assertNotNull(router.tuning).result.length) <= 100)
    }

    /** KiCad: DiffPairTuningStopsAtTrackWidthChanges. */
    @Test
    fun aTunedPairEndsWhereTheWidthChanges() {
        val router = router("issue23550/issue23550")
        val track = router.tracks().single { it.item.id.toString() == "5ca809fb-b7f4-4a3c-b239-272a2b12320f" }
        assertNull(router.startTuning(track.item.start, router.itemOf(track), TuneMode.PAIR, MeanderSettings()))
        val tuning = assertNotNull(router.tuning)
        assertEquals(85_000, tuning.form.width)
        assertEquals(listOf(85_000, 85_000), tuning.traces.map { it.width })
        val widths = router.tracks().associate { it.item.id to it.item.width }
        val world = BoardWorld(BoardRoutingRules(router.book)).world(CornerMode.MITERED_45)
        val pair = assertNotNull(world.pairOf(world.itemsOf(track).first()))
        for (line in listOf(pair.positiveLine, pair.negativeLine)) {
            assertTrue(line.links.isNotEmpty())
            for (link in line.links) assertEquals(85_000, widths[link.parent?.item?.id])
        }
    }

    @Test
    fun pairsStayTogether() {
        val router = router("issue23550/issue23550")
        var tuned = 0
        for (track in router.tracks().filter { it.item.start.distanceTo(it.item.end) > 4e6 }.take(40)) {
            val end = router.start(track, TuneMode.PAIR, MeanderSettings()) ?: continue
            val tuning = assertNotNull(router.tuning)
            if (!tuning.traces.all { router.isClear(it) }) continue
            tuning.settings = MeanderSettings(length = TuneTarget.of(tuning.result.length + 2_000_000))
            if (!router.move(end) || !tuning.hasTurns) continue
            tuned++
            val (first, second) = tuning.traces
            assertTrue(router.isClear(first) && router.isClear(second))
            assertTrue(first.path.distanceTo(second.path.points[second.path.size / 2]) >= tuning.form.gap)
        }
        assertTrue(tuned > 0)
    }

    @Test
    fun aTrackGetsAsLongAsItsPartner() {
        val router = router("issue23550/issue23550")
        val skews = ArrayList<Pair<Long, TuneResult>>()
        for (track in router.tracks().filter { it.item.start.distanceTo(it.item.end) > 4e6 }.take(40)) {
            val end = router.start(track, TuneMode.SKEW, MeanderSettings()) ?: continue
            val tuning = assertNotNull(router.tuning)
            val before = tuning.result.length
            router.move(end)
            skews += before to tuning.result
        }
        assertTrue(skews.isNotEmpty())
        for ((before, result) in skews) {
            if (before > 100_000) assertEquals(TuneResult.Fit.TOO_LONG, result.fit)
            if (result.fit == TuneResult.Fit.TUNED) assertTrue(abs(result.length) <= 100_000)
        }
    }

    @Test
    fun delaysAreTuned() {
        val router = router("time_calculations")
        var tuned = 0
        for (track in router.tracks().filter { it.item.start.distanceTo(it.item.end) > 4e6 }) {
            val end = router.start(track, TuneMode.TRACK, MeanderSettings(isInTime = true)) ?: continue
            val tuning = assertNotNull(router.tuning)
            val wanted = tuning.result.delay + 5_000_000
            tuning.settings = MeanderSettings(isInTime = true, delay = TuneTarget.of(wanted))
            router.move(end)
            if (tuning.result.fit != TuneResult.Fit.TUNED) continue
            tuned++
            assertTrue(abs(tuning.result.delay - wanted) <= 100_000 + 1)
        }
        assertTrue(tuned > 0)
    }

    /** KiCad: TuningPathWalksThroughInlinePad. */
    @Test
    fun aWayGoesOnThroughAPad() {
        val router = router("tuning_path_through_pad")
        val net = router.board.nets.find("Net-(R1-Pad2)")
        val inline = buildList { router.book.facts.view.forEach { if (it is PadItem && it.item.net == net) add(it) } }
            .single { it.footprint?.reference == "R1" && it.item.number == "2" }
        val tracks = router.tracks().filter { it.item.net == net }
        val first = tracks.first { it.item.start == inline.placed.at || it.item.end == inline.placed.at }
        assertNull(router.startTuning(first.item.start, router.itemOf(first), TuneMode.TRACK, MeanderSettings()))
        val way = assertNotNull(router.tuning).ways.single()
        val ends = listOf(way.start, way.end).map { (it?.parent as? PadItem)?.footprint?.reference }
        assertEquals(setOf<String?>("TP1", "R1"), ends.toSet())
        val length = way.items.filterIsInstance<Line>().sumOf { it.path.length }
        assertTrue(length > tracks.sumOf { it.item.start.distanceTo(it.item.end) } * 0.9)
    }

    /** KiCad: DiffPairThroughViaSpansFullStack. */
    @Test
    fun throughViasOfAPairGoThroughAllLayers() {
        val router = router("issue23550/issue23550")
        val pad = buildList { router.book.facts.view.forEach { if (it is PadItem) add(it) } }
            .single { it.item.id.toString() == "ac8b01c9-e917-4508-be81-bb61731d5b93" }
        val item = router.itemOf(pad)
        val choices = SizeChoices()
        assertNull(
            router.startPair(pad.placed.at, item, Layer.FRONT_COPPER, router.sizes(choices, item, Layer.FRONT_COPPER, pad.placed.at)),
        )
        router.toggleVia()
        router.move(pad.placed.at + Point(2_000_000, 2_000_000))
        val vias = assertNotNull(router.changes()).heads.mapNotNull { it.via }
        assertEquals(2, vias.size)
        for (via in vias) {
            assertEquals(router.numbers.all, via.layers)
            assertEquals(router.numbers.all, via.hole?.layers)
        }
    }
}
