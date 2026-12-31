package dittotrace.board.checks

import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.Via
import dittotrace.board.length
import dittotrace.board.lengths.RouteLength
import dittotrace.board.lengths.RouteMeter
import dittotrace.board.lengths.RoutePart
import dittotrace.board.lengths.ledInto
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.reversed
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Lengths of whole nets and of ways between pads. */
class RouteMeterTest {
    private val RuleBook.meter get() = RouteMeter(facts, settings)

    private fun RuleBook.ofNet(name: String): List<PlacedItem> = buildList {
        facts.view.forEach { if (it.net != 0 && board.nets.name(it.net) == name) add(it) }
    }

    private fun RuleBook.length(items: List<PlacedItem>, isJoined: Boolean = true): RouteLength = items.mapNotNull(meter::partOf).let {
        if (isJoined) meter.measureJoined(it, null) else meter.measure(it, null)
    }

    @Test
    fun aViaCountsAsFarAsItCarriesASignal() {
        val book = kicadBook("issue22536")
        val passages = book.ofNet("Net-(J1-Pin_3)").mapNotNull { book.meter.partOf(it) as? RoutePart.Passage }
        assertEquals(2, passages.size)
        for (passage in passages) assertEquals(setOf(Layer.FRONT_COPPER, Layer.inner(1)), setOf(passage.first, passage.last))
    }

    @Test
    fun tracksOfAllWidthsCount() {
        val book = kicadBook("issue18045/test_proj")
        val tracks = book.ofNet("/TEST1_P").filterIsInstance<TrackItem>()
        assertTrue(tracks.map { it.item.width }.toSet().size >= 2)
        val sum = tracks.sumOf { it.item.length }
        assertEquals(sum, book.length(tracks).tracks, sum / 100)
    }

    @Test
    fun aViaOutsideTheMiddleOfItsPadCounts() {
        val book = kicadBook("issue23690_via_in_pad")
        val length = book.length(book.ofNet("/ABC"))
        assertEquals(2, length.viaCount)
        assertEquals(2.0 * book.board.stackup.distance(Layer.FRONT_COPPER, Layer.inner(1)), length.vias)
    }

    /** As a router measures, which has no time to join the tracks, and as the checks do. */
    @Test
    fun aSkewIsNearlyTheSameInBothWaysToMeasure() {
        val book = kicadBook("drc_skew/drc_skew")
        fun skew(pair: String, isJoined: Boolean) =
            abs(book.length(book.ofNet("/${pair}_P"), isJoined).total - book.length(book.ofNet("/${pair}_N"), isJoined).total)
        for (pair in listOf("net1", "net2", "net3")) assertEquals(skew(pair, true), skew(pair, false), 0.1 * MM, pair)
    }

    @Test
    fun aLengthDoesNotDependOnTheOrderOfTheItems() {
        fun track(layer: String, from: String, to: String) =
            "(segment (start $from) (end $to) (width 0.115) (layer \"$layer\") (net \"sig\")) "
        val bend = "-0.135 -0.135"
        val far = "-5 -0.135"
        val book = book(
            "(via (at 0 0) (size 0.4) (drill 0.2) (layers \"F.Cu\" \"B.Cu\") (net \"sig\")) " + track("F.Cu", bend, "0 0") +
                track("F.Cu", far, bend) + track("B.Cu", bend, "0 0") + track("B.Cu", far, bend),
        )
        val items = book.ofNet("sig")
        assertEquals(5, items.size)
        assertEquals(1, orders(items).map { book.length(it).total }.toSet().size)
    }

    private fun <T> orders(items: List<T>): List<List<T>> =
        if (items.size < 2) listOf(items) else items.flatMap { first -> orders(items - first).map { listOf(first) + it } }

    @Test
    fun aWayBetweenPadsLeavesStubsOut() {
        val ways = listOf("IC13-*" to "IC5-*", "IC14-*" to "IC13-*", "IC14-*" to "IC5-*")
        val case = KicadCase("vme-wren")
        val rules = ways.withIndex().joinToString(" ", "(version 1) ") { (i, way) ->
            "(rule \"$i\" (condition \"A.Type == 'Track' && A.fromTo('${way.first}', '${way.second}')\") (constraint assertion \"A.Width < 0mm\"))"
        }
        val book = case.book(rules = rules)
        val found = book.faults(BoardCheck.ASSERTION_FAILURE).groupBy { it.rule?.name }
        assertEquals(setOf("0", "1", "2"), found.keys)
        val stubs = listOf(
            "a3d802ab-9f62-4af9-bede-c434ed3c8a04",
            "8f7b701b-882b-4d7a-8bce-ee260d8cda20",
            "ae779f5e-ce97-494b-bcb4-6e638e9502e3",
        ).map { Uuid.parse(it) }
        assertTrue(found.values.flatten().none { it.ids.first() in stubs })
    }

    @Test
    fun aLengthCanBeAskedOfTheWayBetweenPads() {
        val rules = "(version 1) (rule way (condition \"A.fromTo('IC13-*', 'IC5-*')\") (constraint length (max 1mm)))"
        val book = KicadCase("vme-wren").book(rules = rules)
        val lengths = book.faults(BoardCheck.LENGTH).associate { fault ->
            val pad = fault.items.firstNotNullOf { book.facts.view[it] }
            book.board.nets.name(pad.net) to fault.text.substringAfter("actual ").substringBefore(" mm").toDouble()
        }
        val expected = mapOf("/DDR4-PS.A3" to 17.6744, "/DDR4-PS.BA1" to 17.5062, "/DDR4-PS.A13" to 17.5885, "/DDR4-PS.A7" to 18.3494)
        for ((net, length) in expected) assertEquals(length, lengths[net] ?: 0.0, 0.003, net)
    }

    private fun line(vararg arcs: Arc) = Polyline().also { line -> arcs.forEach { line.add(it) } }

    private val middle = Point(189_190_000, 46_760_000)

    private fun pad(form: String) = book("(footprint \"f\" (layer \"F.Cu\") (at 189.19 46.76) (pad \"1\" smd $form (layers \"F.Cu\")))")
        .facts.view.let { view -> buildList { view.forEach { if (it is PadItem) add(it.placed) } }.single() }

    /** What [line] comes to after [change], which has to be the same for the line the other way round. */
    private fun changed(line: Polyline, change: Polyline.() -> Polyline): Double {
        val length = line.change().length.toDouble()
        assertEquals(length, line.reversed().change().length.toDouble(), length / 200)
        return length
    }

    @Test
    fun curvesAreMadeStraightInTheirPad() {
        val pad = pad("roundrect (size 2.54 1.27) (roundrect_rratio 0.15)")
        val curve = line(Arc(middle, Point(190_382_763, 46_815_467), Point(189_758_445, 47_833_301)))
        assertEquals(2.4778 * MM, changed(curve) { ledInto(pad, Layer.FRONT_COPPER) }, 0.05 * MM)
        val turn = Point(190_430_000, 46_760_000)
        val curves = line(
            Arc(middle, Point(189_810_000, 46_140_000), turn),
            Arc(turn, Point(191_310_000, 47_640_000), Point(192_190_000, 46_760_000)),
        )
        assertEquals(3.8246 * MM, changed(curves) { ledInto(pad, Layer.FRONT_COPPER) }, 0.08 * MM)
    }

    @Test
    fun linesAreMadeStraightInTheirViaAsInAPad() {
        val via = Via(Uuid.NIL, middle, PadStack(PadShape(PadShape.Kind.CIRCLE, Point(1_270_000, 1_270_000))))
        val straight = Polyline(listOf(middle, middle + Point(5 * MM, 0)))
        assertEquals(5.0 * MM, changed(straight) { ledInto(via, Layer.FRONT_COPPER) }, 1.0)
        val curve = line(Arc(middle, Point(190_382_763, 46_815_467), Point(189_758_445, 47_833_301)))
        val inPad = changed(curve) { ledInto(pad("circle (size 1.27 1.27)"), Layer.FRONT_COPPER) }
        assertEquals(inPad, changed(curve) { ledInto(via, Layer.FRONT_COPPER) }, inPad / 200)
    }

    @Test
    fun joinedCurvesKeepTheirLength() {
        val book = book(
            "(segment (start 0 0) (end 5 0) (width 0.2) (layer \"F.Cu\") (net \"a\")) " +
                "(arc (start 5 0) (mid 6 1) (end 7 0) (width 0.2) (layer \"F.Cu\") (net \"a\"))",
        )
        val sum = 5.0 * MM + PI * MM
        for (isJoined in listOf(true, false)) assertEquals(sum, book.length(book.ofNet("a"), isJoined).total, sum / 10_000)
    }
}
