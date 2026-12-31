package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.files.readBoard
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.model.Outcome
import dittotrace.model.TextQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SearchingTest {
    private fun part(reference: String, value: String, library: String, net: String) =
        "(footprint \"$library\" (layer \"F.Cu\") (at 0 0) (property \"Reference\" \"$reference\" (at 0 0 0) (layer \"F.SilkS\"))" +
            "(property \"Value\" \"$value\" (at 0 0 0) (layer \"F.Fab\")) (fp_text user \"mark 10k\" (at 0 0) (layer \"F.SilkS\"))" +
            "(pad \"1\" smd rect (at 0 0) (size 1 1) (layers \"F.Cu\") (net \"$net\")))"

    private fun track(width: Double, net: String, layer: String = "F.Cu") =
        "(segment (start 0 0) (end 9 9) (width $width) (layer \"$layer\") (net \"$net\"))"

    private val board = readBoard(
        (
            "(kicad_pcb (version 20260101) (generator \"test\") (layers (0 \"F.Cu\" signal) (2 \"B.Cu\" signal))" +
                part("R1", "10k", "L:A", "D0") + part("R2", "10k", "L:B", "D1") + part("C1", "1u", "L:A", "GND") +
                track(0.2, "D0") + track(0.3, "D1") + track(0.2, "GND", "B.Cu") +
                "(gr_text \"Uses 10k parts\" (at 0 0) (layer \"F.SilkS\")))"
            ).encodeToByteArray(),
    ).value

    private fun Board.after(command: ReplaceTexts) = assertIs<Outcome.Done<Board>>(command.applyTo(this)).design

    @Test
    fun textsOfFootprintsAndTheBoardAreFoundAndReplaced() {
        val query = TextQuery("10k")
        val found = board.find(query)
        assertEquals(6, found.size)
        assertEquals(2, board.find(query, SearchScope(fields = setOf("Value"))).size)
        assertEquals(2, board.find(query, SearchScope(items = setOf(0))).size)
        val after = board.after(ReplaceTexts(query, "4k7", found))
        assertEquals(listOf("4k7", "4k7", "1u"), after.all<Footprint>().map { it.value }.toList())
        assertEquals(listOf("Uses 4k7 parts"), after.all<BoardText>().map { it.content.text }.toList())
        assertEquals(6, after.find(TextQuery("4k7")).size)
    }

    @Test
    fun referencesStayUnlessAskedFor() {
        val query = TextQuery("R", isWholeWord = false, matchesCase = true)
        val found = board.find(query, SearchScope(fields = setOf("Reference")))
        assertEquals(2, found.size)
        assertEquals(board, board.after(ReplaceTexts(query, "RX", found)))
        val after = board.after(ReplaceTexts(query, "RX", found, replacesReferences = true))
        assertEquals(listOf("RX1", "RX2", "C1"), after.all<Footprint>().map { it.reference }.toList())
    }

    @Test
    fun netsAreFoundByName() {
        assertEquals(listOf("D0", "D1"), board.findNets(TextQuery("D?", TextQuery.Kind.WILDCARDS)).map(board.nets::name))
    }

    @Test
    fun everythingLikeTheChosenIsFound() {
        val view = BoardView(BoardTexts(board, StillWorld))
        val alike = Alike(view) { if (it == "GND") "Power" else "Default" }
        fun handles(chosen: ItemKey, vararg traits: Trait) =
            alike.find(checkNotNull(view[chosen]), traits.toSet()).map { it.key.handle }.sorted()
        assertEquals(listOf(0, 1), handles(ItemKey(0), Trait.VALUE))
        assertEquals(listOf(0, 2), handles(ItemKey(0), Trait.LIBRARY_FOOTPRINT))
        assertEquals(listOf(0), handles(ItemKey(0), Trait.LIBRARY_FOOTPRINT, Trait.VALUE))
        assertEquals(listOf(3, 5), handles(ItemKey(3), Trait.KIND, Trait.SIZE))
        assertEquals(listOf(3, 4), handles(ItemKey(3), Trait.KIND, Trait.NET_CLASS))
        assertEquals(listOf(3, 4), handles(ItemKey(3), Trait.KIND, Trait.NET_GROUP))
        // The pads of the net are found too.
        assertEquals(listOf(0, 3), handles(ItemKey(3), Trait.NET))
        assertEquals(listOf(3), handles(ItemKey(3)))
        val byWidth = alike.find(checkNotNull(view[ItemKey(3)]), setOf(Trait.KIND), setOf(ItemProperty.LINE_WIDTH))
        assertEquals(listOf(3, 5), byWidth.map { it.key.handle }.sorted())
    }

    @Test
    fun namesOfNetsAreGroupedByWhatTheyBeginWith() {
        assertEquals(List(3) { "/ram/DQ" }, listOf("/ram/DQ0", "/ram/DQ[12]", "/ram/DQ7").map(Alike::groupOfNet))
        assertEquals("USB", Alike.groupOfNet("USB_P"))
        assertEquals("5", Alike.groupOfNet("5"))
    }
}
