package dittotrace.board.generators

import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.Track
import dittotrace.board.TrackSegment
import dittotrace.board.lengths.EqualNets
import dittotrace.board.lengths.NetList
import dittotrace.board.lengths.equalNets
import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.routing.TuneMode
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Nets of a class that asks for equal lengths. */
class EqualMatchTest {
    private val random = Random(5)

    private fun bus(vararg ends: Int): RuleBook {
        val nets = ends.withIndex().joinToString(" ") { (i, to) ->
            val name = "Q$i"
            """(footprint "P" (layer "F.Cu") (at 0 0)
                (pad "1" smd rect (at 0 ${i * 10}) (size 0.4 0.4) (layers "F.Cu") (net "$name"))
                (pad "2" smd rect (at $to ${i * 10}) (size 0.4 0.4) (layers "F.Cu") (net "$name")))
                (segment (start 0 ${i * 10}) (end $to ${i * 10}) (width 0.2) (layer "F.Cu") (net "$name"))"""
        }
        val project = """{"net_settings": {"meta": {"version": 5},
            "classes": [{"name": "Default"}, {"name": "Q", "priority": 0, "equal_lengths": true}],
            "netclass_patterns": [{"netclass": "Q", "pattern": "Q*"}]}}"""
        return bookOf(nets, project = project)
    }

    private fun RuleBook.group(): EqualNets = NetList(facts, settings).equalNets(facts).single()

    private fun RuleBook.net(name: String): Int = assertNotNull(facts.board.nets.find(name))

    @Test
    fun shortNetsGetJustLongEnough() {
        val book = bus(40, 36, 39)
        val group = book.group()
        assertEquals(listOf("Q0", "Q1", "Q2"), group.nets.map { it.name })
        assertEquals("Q0" to "Q1", group.longest?.name to group.shortest?.name)
        assertEquals(4e6, group.apart)
        assertEquals(39.5e6..40e6, group.spanFor(book.net("Q1")))
        val made = book.withEqualLengths(group.nets.map { it.net }, random = random)
        assertEquals(emptyList(), made.short)
        val now = book.after(made.board).group()
        assertTrue(now.areEqual)
        for (net in now.nets.drop(1)) assertEquals(39.52e6, assertNotNull(net.amount), 0.02e6)
        val waves = made.board.all<Generator>().map { assertNotNull(TuningPattern.of(it)) }.toList()
        assertEquals(setOf("Q1", "Q2"), waves.map { it.net }.toSet())
        assertTrue(waves.none { it.overridesRules })
    }

    @Test
    fun wavesGoWhereTheyAreAskedFor() {
        val book = bus(40, 36)
        val net = book.net("Q1")
        fun made(from: Int, to: Int): EqualMatch {
            val place = Segment(Point(from, 10_000_000), Point(to, 10_000_000))
            return book.withEqualLengths(listOf(net), random = random, places = mapOf(net to place))
        }
        val waves = made(20_000_000, 30_000_000)
        assertEquals(emptyList(), waves.short)
        val turns = waves.board.all<Track>().filter { it.net == net && (it.start.y != 10_000_000 || it.end.y != 10_000_000) }.toList()
        assertTrue(turns.isNotEmpty() && turns.all { it.start.x in 20_000_000..30_000_000 && it.end.x in 20_000_000..30_000_000 })
        // There is no room for so much on so little of it, and it is not put elsewhere then.
        assertEquals(listOf(net), made(20_000_000, 20_500_000).short)
    }

    @Test
    fun wavesFollowWhatTheClassAsksForLater() {
        val book = bus(40, 36)
        val nets = book.group().nets.map { it.net }
        val waved = book.after(book.withEqualLengths(nets, random = random).board)
        // The longest net gets shorter, and so do the waves.
        val shorter = waved.after(
            waved.facts.board.edited {
                waved.facts.board.items.forEach { handle, item ->
                    if (item is Track && item.net == nets[0]) set(handle, (item as TrackSegment).copy(end = mm(38.0, 0.0)))
                    if (item is Footprint && item.pads.any { it.net == nets[0] }) {
                        set(handle, item.copy(pads = item.pads.map { if (it.number == "2") it.copy(at = mm(38.0, 0.0)) else it }))
                    }
                }
            },
        )
        val again = shorter.after(shorter.withEqualLengths(nets, random = random).board)
        assertEquals(37.52e6, assertNotNull(again.group().nets[1].amount), 0.02e6)
        assertEquals(1, again.facts.board.all<Generator>().count())
        // An edit of the waves asks the class too.
        val edit = PatternEdit(shorter, shorter.facts.board.generator, random)
        assertNull(edit.lay(edit.pattern))
        assertEquals(37.52e6, assertNotNull(shorter.after(edit.board()).group().nets[1].amount), 0.02e6)
    }

    @Test
    fun netsWithoutRoomAreNamed() {
        val book = bus(40, 2)
        assertEquals(listOf(book.net("Q1")), book.withEqualLengths(book.group().nets.map { it.net }, random = random).short)
    }

    /** A net of 40 mm, and a pair beside it whose tracks end where they are told to. */
    private fun withPair(positive: Int, negative: Int): RuleBook {
        fun net(name: String, y: Double, to: Int) = """(footprint "P" (layer "F.Cu") (at 0 0)
            (pad "1" smd rect (at 0 $y) (size 0.2 0.2) (layers "F.Cu") (net "$name"))
            (pad "2" smd rect (at $to $y) (size 0.2 0.2) (layers "F.Cu") (net "$name")))
            (segment (start 0 $y) (end $to $y) (width 0.2) (layer "F.Cu") (net "$name"))"""
        val project = """{"net_settings": {"meta": {"version": 5},
            "classes": [{"name": "Default"}, {"name": "Q", "priority": 0, "equal_lengths": true, "equal_in_pairs": true}],
            "netclass_patterns": [{"netclass": "Q", "pattern": "Q*"}]}}"""
        return bookOf(net("Q0", 20.0, 40) + net("Q_P", 0.0, positive) + net("Q_N", 0.4, negative), project = project)
    }

    @Test
    fun aPairIsLengthenedTogether() {
        val book = withPair(36, 36)
        val made = book.withEqualLengths(listOf(book.net("Q_N")), mode = TuneMode.PAIR, random = random)
        assertEquals(emptyList(), made.short)
        val now = book.after(made.board).group()
        assertTrue(now.areEqual)
        assertEquals(TuneMode.PAIR, TuningPattern.of(made.board.generator)?.mode)
    }

    @Test
    fun theShorterOfAPairIsMadeAsLongAsTheOther() {
        val book = withPair(38, 36)
        val made = book.withEqualLengths(listOf(book.net("Q_P")), mode = TuneMode.SKEW, random = random)
        assertEquals(emptyList(), made.short)
        val amounts = book.after(made.board).group().nets.associate { it.name to assertNotNull(it.amount) }
        assertEquals(38e6, amounts["Q_P"])
        assertEquals(38e6, assertNotNull(amounts["Q_N"]), 0.1e6)
    }
}
