package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.drawing.Figure
import dittotrace.model.Layer
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiagnosisTest {
    private val bench = Bench()
    private val diagnoser = ConstraintDiagnoser()

    private fun diagnose() = diagnoser.diagnose(bench.board)

    private fun fixedLine(y: Int) = bench.line(at(0, y), at(10, y)).also { bench.fix(it.start, it.end) }

    @Test
    fun eachGroupIsJudgedByItself() {
        val firm = fixedLine(0)
        val loose = bench.line(at(0, 20), at(10, 22))
        bench.must(Constraint.Kind.HORIZONTAL, loose.whole)
        bench.line(at(0, 40), at(5, 40))
        val found = diagnose()
        assertEquals(mapOf(firm to Hold.FIRM, loose to Hold.LOOSE), found.holds)
        assertTrue(found.freedom > 0)
    }

    @Test
    fun contradictionsAreFound() {
        val line = bench.line(at(0, 0), at(10, 0))
        bench.fix(line.start)
        bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 10)
        bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 8)
        val doomed = bench.line(at(0, 60), at(10, 62))
        val other = bench.line(at(0, 80), at(10, 80))
        val level = bench.must(Constraint.Kind.HORIZONTAL, doomed.whole)
        val upright = bench.must(Constraint.Kind.VERTICAL, doomed.whole)
        bench.must(Constraint.Kind.EQUAL_LENGTH, doomed.whole, other.whole)
        val found = diagnose()
        assertEquals(Hold.CONTRADICTORY, found.holds[line])
        assertTrue(level.id in found.conflicting || upright.id in found.conflicting)
    }

    @Test
    fun whereALineShrinksToNothingOnlyItsOwnConstraintsAreBlamed() {
        val doomed = bench.line(at(0, 0), at(10, 2))
        val other = bench.line(at(0, 0), at(10, 0))
        val level = bench.must(Constraint.Kind.HORIZONTAL, doomed.whole)
        val upright = bench.must(Constraint.Kind.VERTICAL, doomed.whole)
        bench.must(Constraint.Kind.COINCIDENT, doomed.start, other.start)
        val apart = bench.must(Constraint.Kind.HORIZONTAL, other.whole)
        val measure = bench.must(Constraint.Kind.FIXED_LENGTH, doomed.whole, value = 5, isDriving = false)
        val model = bench.model()
        assertTrue(model.settle(isSteady = false))
        val conflicting = model.state().conflicting
        assertTrue(level.id in conflicting || upright.id in conflicting)
        assertFalse(apart.id in conflicting || measure.id in conflicting)
    }

    @Test
    fun whatNamesNothingIsFaulty() {
        val line = bench.line(at(0, 0), at(10, 0))
        val gone = Uuid.random(Random(99))
        val dangling = bench.must(Constraint.Kind.COINCIDENT, line.end, gone.start)
        assertEquals(listOf(dangling.id), diagnose().faulty)
        val slanted = bench.line(at(0, 0), at(10, 2))
        val circle = bench.circle(at(0, 20), 5)
        val parallel = bench.must(Constraint.Kind.PARALLEL, slanted.whole, circle.whole)
        bench.must(Constraint.Kind.HORIZONTAL, slanted.whole)
        val round = bench.circle(at(0, 60), 5)
        val start = bench.must(Constraint.Kind.COINCIDENT, round.start, bench.line(at(20, 60), at(30, 60)).start)
        val found = diagnose()
        assertEquals(listOf(dangling.id, parallel.id, start.id).sorted(), found.faulty)
        assertEquals(Hold.LOOSE, found.holds[slanted])
    }

    @Test
    fun aMeasuringConstraintContradictsNothing() {
        val line = bench.line(at(0, 0), at(10, 0))
        bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 5, isDriving = false)
        assertEquals(emptyList(), diagnose().conflicting)
    }

    @Test
    fun theConstraintsOfAFootprintAreThoseOfItsDrawing() {
        val line = bench.line(at(0, 0), at(10, 2))
        bench.must(Constraint.Kind.HORIZONTAL, line.whole)
        val footprint = Footprint(Uuid.random(Random(2)), LibraryId("", "Part"), Layer.FRONT_COPPER).madeOf(bench.board)
        val placed = Board().edited { add(footprint) }
        assertEquals(ConstraintDiagnosis(), ConstraintDiagnoser().diagnose(placed))
        assertEquals(mapOf(line to Hold.LOOSE), ConstraintDiagnoser().diagnose(footprint.asBoard()).holds)
        assertEquals(footprint, footprint.madeOf(footprint.asBoard()))
    }

    @Test
    fun onlyWhatChangedIsSolvedAgain() {
        val line = bench.line(at(0, 0), at(10, 2))
        val length = bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 10)
        val firm = fixedLine(40)
        fun assertFound(solutions: Int, hold: Hold) {
            assertEquals(mapOf(line to hold, firm to Hold.FIRM), diagnose().holds)
            assertEquals(solutions, diagnoser.solutions)
        }
        assertFound(2, Hold.LOOSE)
        bench.change(line, Figure.Segment(at(0, 0), at(12, 5)))
        assertFound(3, Hold.LOOSE)
        assertFound(3, Hold.LOOSE)
        bench.change(length.id) { (it as Constraint).copy(value = 8.0 * MM) }
        assertFound(4, Hold.LOOSE)
        bench.change(length.id) { (it as Constraint).copy(isDriving = false) }
        bench.fix(line.start, line.end)
        assertFound(5, Hold.FIRM)
    }

    @Test
    fun whatIsKnownFromBeforeMakesNoDifference() {
        fixedLine(0)
        val loose = bench.line(at(0, 20), at(10, 22))
        bench.must(Constraint.Kind.HORIZONTAL, loose.whole)
        diagnose()
        val clash = bench.line(at(0, 40), at(10, 40))
        bench.must(Constraint.Kind.FIXED_LENGTH, clash.whole, value = 10)
        bench.must(Constraint.Kind.FIXED_LENGTH, clash.whole, value = 8)
        assertEquals(ConstraintDiagnoser().diagnose(bench.board), diagnose())
        assertEquals(3, diagnoser.solutions)
    }

    @Test
    fun aLineThatShrankToNothingIsInConflictWithItsLength() {
        val bench = Bench()
        val line = bench.line(at(3, 4), at(3, 4))
        val length = bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 30)
        bench.must(Constraint.Kind.HORIZONTAL, line.whole)
        bench.must(Constraint.Kind.VERTICAL, line.whole)
        assertTrue(length.id in ConstraintDiagnoser().diagnose(bench.board).conflicting)
    }
}
