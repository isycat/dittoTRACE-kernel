package dittotrace.board.generators

import dittotrace.board.Generator
import dittotrace.board.Track
import dittotrace.board.TrackSegment
import dittotrace.drawing.addTo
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

    @Test
    fun partsBetweenNetsCountButNeverBelowZero() {
        fun target(least: Long, most: Long) = TuneTarget(least, (least + most) / 2, most)
        assertEquals(target(95_000_000, 115_000_000), target(100_000_000, 120_000_000).without(5_000_000))
        val nothing = target(0, 0)
        assertEquals(nothing, target(100, 200).without(1_000_000_000))
        assertEquals(nothing, target(1_000_000_000, 1_200_000_000).without(3_000_000_000))
        assertEquals(nothing, target(2_000_000_000, 2_000_000_000).without(500_000_000_000_000))
    }
}
