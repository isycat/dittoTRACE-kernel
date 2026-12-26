package dittotrace.board.fixes

import dittotrace.board.BoardText
import dittotrace.board.Track
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.checks.BoardReport
import dittotrace.board.files.readBoard
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.RuleFile
import dittotrace.board.rules.RuleSettings
import dittotrace.board.rules.layers
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.expressions.Surroundings
import dittotrace.model.Severity
import dittotrace.nets.NetClasses
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

class BoardFixesTest {
    private val outline = "(gr_rect (start 0 0) (end 40 40) (stroke (width 0.1) (type solid)) (fill none) (layer \"Edge.Cuts\"))"

    /** What is found on a board of [items] under [rules], where only [checks] count. */
    private fun report(items: String, rules: String, vararg checks: BoardCheck): BoardReport {
        val layers = "(0 \"F.Cu\" signal) (2 \"B.Cu\" signal) (5 \"F.SilkS\" user) (7 \"B.SilkS\" user) (25 \"Edge.Cuts\" user)"
        val text = "(kicad_pcb (version 20261217) (generator \"test\") (layers $layers) $outline $items)"
        val board = readBoard(text.encodeToByteArray()).value
        val facts = BoardFacts(BoardView(BoardTexts(board, StillWorld)), NetClasses())
        val severities = BoardCheck.entries.associateWith { if (it in checks) Severity.ERROR else Severity.IGNORED }
        val user = RuleFile.read("(version 1) $rules", facts::layers).rules
        return BoardReport.of(RuleBook(facts, RuleSettings(severities = severities), user))
    }

    private fun track(x1: Double, y1: Double, x2: Double, y2: Double, net: String, width: Double = 0.2) =
        "(segment (start $x1 $y1) (end $x2 $y2) (width $width) (layer \"F.Cu\") (net \"$net\"))"

    private fun via(x: Double, y: Double, net: String, size: Double = 0.6, drill: Double = 0.3) =
        "(via (at $x $y) (size $size) (drill $drill) (layers \"F.Cu\" \"B.Cu\") (net \"$net\"))"

    private fun rule(kind: String, least: Double) = "(rule r (constraint $kind (min ${least}mm)))"

    private fun BoardReport.firstFix(): Fix = BoardFixes(this).of(violations.single()).first()

    private inline fun <reified T> Fix.all(): List<T> = board.items.items.filterIsInstance<T>()

    @Test
    fun aViaMovesAwayFromATrack() {
        val items = track(5.0, 10.0, 25.0, 10.0, "A") + via(15.0, 10.55, "B") + track(15.0, 10.55, 15.0, 20.0, "B")
        val report = report(items, rule("clearance", 0.2), BoardCheck.CLEARANCE, BoardCheck.UNCONNECTED, BoardCheck.DANGLING_TRACK)
        val fault = report.violations.first { it.check == BoardCheck.CLEARANCE }
        val fix = BoardFixes(report).of(fault).first()
        assertEquals(Fix.Kind.MOVE_VIA, fix.kind)
        assertTrue(fix.report.violations.none { it.check == BoardCheck.CLEARANCE })
        val via = fix.all<Via>().single()
        assertTrue(via.at.y in 10_600_000..10_700_000, "${via.at}")
        assertTrue(fix.all<Track>().any { it.start == via.at || it.end == via.at })
        assertFalse(fix.needsFilling)
    }

    @Test
    fun aTrackMovesWhereTheOtherIsLocked() {
        val locked = track(5.0, 10.0, 25.0, 10.0, "A").dropLast(1) + "(locked yes))"
        val between = track(5.0, 14.0, 11.0, 10.3, "B") + track(11.0, 10.3, 19.0, 10.3, "B") + track(19.0, 10.3, 25.0, 14.0, "B")
        val report = report(locked + between, rule("clearance", 0.2), BoardCheck.CLEARANCE)
        val fault = report.violations.first { it.check == BoardCheck.CLEARANCE }
        val fix = BoardFixes(report).of(fault).first()
        assertEquals(Fix.Kind.MOVE_TRACK, fix.kind)
        assertTrue(fix.report.violations.size < report.violations.size)
    }

    @Test
    fun sizesAreSetToTheLimit() {
        val narrow = report(track(5.0, 10.0, 25.0, 10.0, "A", 0.1), rule("track_width", 0.25), BoardCheck.TRACK_WIDTH).firstFix()
        assertEquals(250_000, narrow.all<TrackSegment>().single().width)
        val hole = report(via(15.0, 15.0, "A", 0.4, 0.2), rule("hole_size", 0.5), BoardCheck.HOLE_SIZE).firstFix()
        assertEquals(700_000 to 500_000, hole.all<Via>().single().let { it.width() to it.drill })
        val ring = report(via(15.0, 15.0, "A", 0.4, 0.3), rule("annular_width", 0.1), BoardCheck.ANNULAR_WIDTH).firstFix()
        assertEquals(500_000 to 300_000, ring.all<Via>().single().let { it.width() to it.drill })
    }

    @Test
    fun aFixThatMakesOtherFaultsIsNotGiven() {
        val beside = track(5.0, 10.4, 25.0, 10.4, "B", 0.25)
        val items = track(5.0, 10.0, 25.0, 10.0, "A", 0.1) + beside
        val rules = rule("track_width", 0.25) + "(rule c (constraint clearance (min 0.2mm)))"
        val report = report(items, rules, BoardCheck.TRACK_WIDTH, BoardCheck.CLEARANCE)
        assertEquals(listOf(BoardCheck.TRACK_WIDTH), report.violations.map { it.check })
        assertTrue(BoardFixes(report).of(report.violations.single()).none())
    }

    @Test
    fun textsAreMirroredAndMadeTaller() {
        fun text(size: Double) = "(gr_text \"A\" (at 10 10) (layer \"B.SilkS\") (effects (font (size $size $size) (thickness 0.15))))"
        val mirrored = report(text(1.0), "", BoardCheck.UNMIRRORED_TEXT_ON_BACK_LAYER).firstFix()
        assertTrue(mirrored.all<BoardText>().single().content.format.isMirrored)
        val tall = report(text(0.5), rule("text_height", 0.8), BoardCheck.TEXT_HEIGHT).firstFix()
        assertEquals(800_000, tall.all<BoardText>().single().content.format.size.y)
    }

    @Test
    fun aLooseEndGoesWithAllThatHangsOnIt() {
        val items = track(5.0, 10.0, 10.0, 10.0, "A") + track(10.0, 10.0, 15.0, 10.0, "A")
        val report = report(items, "", BoardCheck.DANGLING_TRACK)
        val fix = BoardFixes(report).of(report.violations.first()).first()
        assertEquals(Fix.Kind.REMOVE, fix.kind)
        assertTrue(fix.report.violations.size < report.violations.size)
    }
}
