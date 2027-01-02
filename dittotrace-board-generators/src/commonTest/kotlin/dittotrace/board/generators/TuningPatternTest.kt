package dittotrace.board.generators

import dittotrace.board.Generator
import dittotrace.board.Track
import dittotrace.board.TrackSegment
import dittotrace.board.lengths.NetList
import dittotrace.drawing.addTo
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.toList
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.routing.TuneMode
import dittotrace.routing.TuneResult
import dittotrace.routing.TuneTarget
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TuningPatternTest {
    private val random = Random(5)
    private val opened by lazy { kicadBoard("issue17971/issue17971") }
    private val generator: Generator by lazy {
        val id = assertNotNull(Uuid.parse("24d674f0-f4fd-411b-8bf7-cc6e9297d826"))
        opened.board.items[opened.board.handles.getValue(id)] as Generator
    }

    @Test
    fun tracksAreOnTheLayerOfTheirPattern() {
        assertEquals(Layer.BACK_COPPER, generator.layer)
        val moved = opened.board.withPatternOn(Layer.IN_2, generator)
        val now = moved.items[moved.handles.getValue(generator.id)] as Generator
        assertEquals(Layer.IN_2, now.layer)
        val tracks = moved.membersOf(now).filterIsInstance<Track>()
        assertTrue(tracks.isNotEmpty())
        assertEquals(setOf(Layer.IN_2), tracks.map { it.layer }.toSet())
    }

    @Test
    fun straightTracksAreOnTheLayerOfTheirPattern() {
        val moved = opened.board.withPatternOn(Layer.IN_2, generator)
        val now = moved.items[moved.handles.getValue(generator.id)] as Generator
        val bare = opened.rules.after(moved).withoutPattern(now, random)
        assertNull(bare.handles[generator.id])
        val new = bare.all<Track>().filter { it.id !in moved.handles }
        assertTrue(new.isNotEmpty())
        assertEquals(setOf(Layer.IN_2), new.map { it.layer }.toSet())
        assertTrue(now.members.none { it in bare.handles })
    }

    @Test
    fun aPatternLaidOutAsItIsKeepsItsLength() {
        val before = assertNotNull(TuningPattern.of(generator))
        val edit = PatternEdit(opened.rules, generator, random)
        assertNull(edit.lay(edit.pattern))
        val board = edit.board()
        val now = board.items[board.handles.getValue(generator.id)] as Generator
        val after = assertNotNull(TuningPattern.of(now))
        assertEquals(28.9, after.length / 1e6, 0.1)
        assertTrue(after.hasTurns(board.membersOf(now).filterIsInstance<Track>()))
        assertEquals(before.start to before.end, after.start to after.end)
        assertEquals(before.line?.points?.toList(), after.line?.points?.toList())
    }

    @Test
    fun aNewPatternMakesATrackLonger() {
        val track = """(segment (start 0 0) (end 40 0) (width 0.2) (layer "F.Cu") (net "A"))"""
        val book = bookOf(track)
        val made = newGenerator(TuningPattern.TYPE, TuningPattern.NAME, random)
        val wanted = TuningPattern(TuneMode.TRACK, Layer.FRONT_COPPER, mm(5.0, 0.0), mm(35.0, 0.0), net = "A", overridesRules = true)
        val aim = wanted.copy(settings = wanted.settings.copy(length = TuneTarget.of(50_000_000L)))
        val edit = PatternEdit(book, aim.addTo(made), random)
        assertNull(edit.lay(aim))
        val board = edit.board()
        val pattern = assertNotNull(TuningPattern.of(board.generator))
        assertEquals(TuneResult.Fit.TUNED, pattern.fit)
        assertTrue(abs(pattern.length - 50_000_000) < 200_000, "${pattern.length}")
        assertTrue(board.generator.members.size > 10)
        val bare = book.after(board).withoutPattern(board.generator, random)
        val left = bare.all<TrackSegment>().single()
        assertEquals(setOf(mm(0.0, 0.0), mm(40.0, 0.0)), setOf(left.start, left.end))
    }

    private fun footprint(name: String, vararg pads: Triple<Int, Double, String>): String {
        val all = pads.joinToString(" ") { (id, x, net) ->
            """(pad "$id" smd rect (at $x 0) (size 1 1) (layers "F.Cu") (net "$net") (uuid "${ID.dropLast(1)}$id"))"""
        }
        return """(footprint "$name" (layer "F.Cu") (at 0 0) $all)"""
    }

    @Test
    fun aNetIsTunedThroughTheResistorInItsWay() {
        val parts = footprint("J1", Triple(1, 0.0, "A")) +
            footprint("R1", Triple(2, 40.0, "A"), Triple(3, 44.0, "B")) + footprint("J2", Triple(4, 60.0, "B"))
        val tracks = listOf(Triple(0, 40, "A"), Triple(44, 60, "B")).joinToString(" ") { (from, to, net) ->
            """(segment (start $from 0) (end $to 0) (width 0.2) (layer "F.Cu") (net "$net"))"""
        }
        val chain = """(net_chains (net_chain (name "CLK") (members (net "A") (net "B")) (terminal_pad "$ID") (terminal_pad "${ID.dropLast(
            1,
        )}4")))"""
        val book =
            bookOf("$parts $tracks $chain", rules = """(rule r (constraint net_chain_length (min 79.9mm) (opt 80mm) (max 80.1mm)))""")
        val before = NetList(book.facts, book.settings)
        assertEquals(listOf("A" to 0, "B" to 0), before.nets.map { it.name to it.missing })
        assertEquals(60e6, before.chains.single().length)
        val aim = TuningPattern(TuneMode.TRACK, Layer.FRONT_COPPER, mm(5.0, 0.0), mm(35.0, 0.0), net = "A")
        val edit = PatternEdit(book, aim.addTo(newGenerator(TuningPattern.TYPE, TuningPattern.NAME, random)), random)
        assertNull(edit.lay(aim))
        val now = before.after(book.after(edit.board()).facts)
        val state = now.chains.single()
        assertTrue(state.isWhole && state.route.isWhole)
        assertEquals(80e6, state.length, 0.1e6)
        assertSame(before.nets[1], now.nets[1])
    }

    @Test
    fun tracksOfABundleGetTheLengthOfTheLongest() {
        val items = listOf(
            Triple(0, 40, "A"),
            Triple(10, 36, "B"),
            Triple(20, 32, "C"),
            Triple(30, 2, "D"),
        ).joinToString(" ") { (y, to, net) ->
            """(segment (start 0 $y) (end $to $y) (width 0.2) (layer "F.Cu") (net "$net"))"""
        }
        val book = bookOf(items)
        val nets = listOf("A", "B", "C", "D").map { assertNotNull(book.facts.board.nets.find(it)) }
        val made = book.withMatchedLengths(nets, random = random)
        assertEquals(40_000_000, made.length)
        assertEquals(nets.takeLast(1), made.short)
        val list = NetList(book.after(made.board).facts, book.settings)
        for (net in nets.dropLast(1)) assertEquals(40e6, assertNotNull(list[net]).length.total, 0.1e6)
        val place = Segment(Point(20_000_000, 10_000_000), Point(30_000_000, 10_000_000))
        val placed = book.withMatchedLengths(nets, random = random, places = mapOf(nets[1] to place)).board.all<Track>()
        val turns = placed.filter { it.net == nets[1] && (it.start.y != 10_000_000 || it.end.y != 10_000_000) }.toList()
        assertTrue(turns.isNotEmpty() && turns.all { it.start.x in 20_000_000..30_000_000 })
    }

    @Test
    fun partsBetweenNetsCountButNeverBelowZero() {
        fun target(least: Long, most: Long) = TuneTarget(least, (least + most) / 2, most)
        assertEquals(target(95_000_000, 115_000_000), target(100_000_000, 120_000_000).without(5_000_000))
        val nothing = target(0, 0)
        assertEquals(nothing, target(100, 200).without(1_000_000_000))
        assertEquals(nothing, target(1_000_000_000, 1_200_000_000).without(3_000_000_000))
        assertEquals(nothing, target(2_000_000_000, 2_000_000_000).without(500_000_000_000_000))
    }

    private companion object {
        const val ID = "00000000-0000-4000-8000-000000000001"
    }
}
