package dittotrace.board.checks

import dittotrace.board.project.ruleSettings
import dittotrace.board.project.withExclusions
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.Exclusion
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.RuleSettings
import dittotrace.files.Json
import dittotrace.files.format
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.testkit.kicadText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Faults that a project says are not to be counted. */
class ExclusionsTest {
    private val unrouted = "(segment (start 0 0) (end 1 0) (width 0.2) (layer \"F.Cu\") (net \"A\")) " +
        "(segment (start 3 0) (end 4 0) (width 0.2) (layer \"F.Cu\") (net \"A\")) " +
        "(segment (start 9 0) (end 10 0) (width 0.2) (layer \"F.Cu\") (net \"A\"))"

    private fun RuleBook.accepting(exclusions: List<Exclusion>) = RuleBook(facts, settings.copy(exclusions = exclusions), userRules)

    private fun settings(text: String): RuleSettings = ruleSettings(Json.parse(text) as Json.Object)

    /** What is left of [exclusions] in the text of a project that keeps them. */
    private fun saved(project: String, exclusions: List<Exclusion>): List<Exclusion> =
        settings((Json.parse(project) as Json.Object).withExclusions(exclusions).format()).exclusions

    @Test
    fun anAcceptedFaultStaysAcceptedWithItsComment() {
        val book = book(unrouted)
        val open = book.report().of(BoardCheck.UNCONNECTED)
        assertEquals(2, open.size)
        assertTrue(open.none { it.isExcluded })
        val again = book.accepting(listOf(open[1].toExclusion("Test exclusion comment"))).report().of(BoardCheck.UNCONNECTED)
        assertEquals(listOf(null, "Test exclusion comment"), again.map { it.exclusion?.comment })
    }

    @Test
    fun aProjectKeepsWhatItAcceptsAndWhatIsAdded() {
        val project = kicadText("qa/data/pcbnew/issue17429.kicad_pro")
        val own = settings(project).exclusions
        assertEquals(10, own.size)
        val added = (1..2).map { i ->
            val items = listOf("12345678-1234-1234-1234-12345678000$i", "87654321-4321-4321-4321-87654321000$i")
            Exclusion(
                BoardCheck.UNCONNECTED,
                Point(1000 * i, 1000 * i),
                items.map {
                    assertNotNull(Uuid.parse(it))
                },
                comment = "Exclusion $i",
            )
        }
        val kept = saved(project, own + added)
        assertEquals(12, kept.size)
        for ((one, other) in (own + added).zip(kept)) {
            assertTrue(one.isSameFault(other))
            assertEquals(one.comment, other.comment)
        }
    }

    /** Some of the faults of this board are at one place on several layers. */
    @Test
    fun everyFaultOfABoardCanBeAccepted() {
        val case = KicadCase("issue25101")
        val book = case.book()
        val found = book.report().violations
        val accepted = found.map { it.toExclusion() }.distinct()
        assertTrue(accepted.size < found.size)
        val kept = saved("{}", accepted)
        assertEquals(accepted.size, kept.size)
        val again = book.accepting(kept).report().violations
        assertEquals(found.size, again.size)
        assertEquals(emptyList(), again.filter { !it.isExcluded }.map { it.text })
    }
}
