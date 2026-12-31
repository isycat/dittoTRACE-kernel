package dittotrace.board.checks

import dittotrace.board.rules.Constraint
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.Limits
import dittotrace.board.rules.Rule
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.explain
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.model.Layer
import dittotrace.nets.NetClass
import dittotrace.nets.NetClasses
import kotlin.test.Test
import kotlin.test.assertEquals

class ReasonsInWordsTest {
    @Test
    fun aGapIsExplainedInSentences() {
        val start = book(
            "(net 1 \"A\") (net 2 \"B\") (segment (start 0 0) (end 5 0) (width 0.2) (layer \"F.Cu\") (net 1))" +
                "(segment (start 0 1) (end 5 1) (width 0.2) (layer \"F.Cu\") (net 2))",
            classes = NetClasses(NetClass("Default", clearance = 200_000, trackWidth = 250_000)),
        )
        val rule = Rule("wide", listOf(Constraint(ConstraintKind.CLEARANCE, Limits(least = 500_000))))
        val book = RuleBook(start.facts, start.settings, listOf(rule))
        val tracks = ArrayList<PlacedItem>()
        book.facts.view.forEach { if (it is TrackItem) tracks += it }
        fun why(book: RuleBook, kind: ConstraintKind, b: PlacedItem?) =
            Judge(book).explain(kind, tracks[0], b, Layer.FRONT_COPPER).inWords()
        assertEquals(
            listOf(
                "The clearance is at least 0.5000 mm, set by rule 'wide'.",
                "Netclass 'Default' asks for at least 0.2000 mm, but does not count here.",
            ),
            why(book, ConstraintKind.CLEARANCE, tracks[1]),
        )
        assertEquals(
            listOf("The clearance is at least 0.2000 mm, set by netclass 'Default'."),
            why(start, ConstraintKind.CLEARANCE, tracks[1]),
        )
        assertEquals(listOf("Nothing sets a skew here."), why(start, ConstraintKind.SKEW, null))
    }
}
