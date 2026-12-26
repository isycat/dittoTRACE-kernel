package dittotrace.board.rules

import dittotrace.board.TrackSegment
import dittotrace.board.files.readBoard
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals

class BoardFactsTest {
    @Test
    fun netsCanBeAskedForAfterManyEdits() {
        val track = "(segment (start 0 0) (end 1 0) (width 0.2) (layer \"F.Cu\") (net \"A\"))"
        val text = "(kicad_pcb (version 20261217) (generator \"test\") (layers (0 \"F.Cu\" signal) (2 \"B.Cu\" signal)) $track $track)"
        var facts = BoardFacts(BoardView(BoardTexts(readBoard(text.encodeToByteArray()).value, StillWorld)))
        assertEquals(0, facts.connectivity.value.gapCount)
        val handle = facts.board.items.handles.first()
        repeat(EDITS) {
            val old = facts.board.items[handle] as TrackSegment
            facts = facts.after(facts.board.edited { set(handle, old.copy(start = old.start + UP, end = old.end + UP)) })
        }
        assertEquals(1, facts.connectivity.value.gapCount)
    }

    private companion object {
        const val EDITS = 20_000
        val UP = Point(0, 1000)
    }
}
