package dittotrace.board.checks

import dittotrace.board.Footprint
import dittotrace.board.edited
import dittotrace.board.rules.BoardCheck
import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import dittotrace.model.Lookup
import kotlin.test.Test
import kotlin.test.assertEquals

/** Two footprints of one library on a board. */
class LibraryFaultsTest {
    private fun part(name: String, x: Int) = """(footprint "Parts:$name" (layer "F.Cu") (uuid "11111111-1111-4111-8111-1111111111$x")
        (at $x 10) (pad "1" smd rect (at 0 0) (size 1 1) (layers "F.Cu") (uuid "11111111-1111-4111-8111-2222222222$x")))"""

    private val book = book("${part("One", 10)} ${part("Two", 20)}")
    private val footprints = book.board.all<Footprint>().associateBy { it.source }

    private fun Footprint.widened() = copy(pads = pads.map { it.copy(at = it.at + Point(MM / 10, 0)) })

    private fun libraryOf(footprints: Map<LibraryId, Footprint>, other: Lookup<Footprint>) =
        BoardSurroundings(libraries = { id -> footprints[id]?.let { Lookup.Found(it) } ?: other })

    private fun BoardReport.told() = of(BoardCheck.DIFFERS_FROM_LIBRARY, BoardCheck.NOT_IN_LIBRARY).map { it.check to it.text }

    @Test
    fun footprintsAreComparedWithTheirLibrary() {
        assertEquals(emptyList(), book.report().told())
        assertEquals(emptyList(), book.report(libraryOf(footprints, Lookup.NoItem)).told())
        val changed = footprints.filterKeys { it.name == "One" }.mapValues { it.value.widened() }
        assertEquals(
            setOf(BoardCheck.DIFFERS_FROM_LIBRARY, BoardCheck.NOT_IN_LIBRARY),
            book.report(libraryOf(changed, Lookup.NoItem)).told().map { it.first }.toSet(),
        )
    }

    @Test
    fun aReportGoesOnWithOtherLibraries() {
        val changed = libraryOf(footprints.mapValues { it.value.widened() }, Lookup.NoItem)
        val bare = book.report()
        val compared = bare.after(book, surroundings = changed)
        assertEquals(book.report(changed).told(), compared.told())
        assertEquals(2, compared.told().size)
        val mended = book.after(book.board.edited { remove(book.board.items.handles.first()) })
        assertEquals(1, compared.after(mended).told().size)
        assertEquals(emptyList(), compared.after(book, surroundings = BoardSurroundings()).told())
    }
}
