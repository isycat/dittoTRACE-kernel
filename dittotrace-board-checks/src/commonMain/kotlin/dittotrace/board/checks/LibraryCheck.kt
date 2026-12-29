package dittotrace.board.checks

import dittotrace.board.Footprint
import dittotrace.board.differences
import dittotrace.board.rules.BoardCheck
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PlacedItem
import dittotrace.drawing.DrawingSheet
import dittotrace.model.LibraryId
import dittotrace.model.Lookup

/** Finds a footprint in the libraries of the program. Several threads ask it at once. */
fun interface FootprintLibraries {
    fun find(id: LibraryId): Lookup<Footprint>
}

/** What a board is checked against besides its rules: the [frame] drawn about it, and [libraries]. What is null is not checked. */
class BoardSurroundings(val frame: DrawingSheet? = null, val libraries: FootprintLibraries? = null)

/** Footprints that are not in their library, or not as they are there. */
internal object LibraryCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.NOT_IN_LIBRARY, BoardCheck.DIFFERS_FROM_LIBRARY)

    override fun isNeeded(scope: CheckScope): Boolean = scope.surroundings.libraries != null

    override fun isOutdated(scope: CheckScope, older: CheckScope): Boolean = scope.surroundings.libraries !== older.surroundings.libraries

    override fun check(item: PlacedItem, desk: Desk) {
        if (item !is FootprintItem || item.item.source.library.isEmpty()) return
        val (library, name) = item.item.source
        val found = desk.scope.libraryFootprints.getValue(item.item.source).value
        val missing = when (found) {
            is Lookup.Found -> {
                if (!desk.wants(BoardCheck.DIFFERS_FROM_LIBRARY)) return
                val layers = desk.scope.board.layers.enabled
                if (item.item.differences(found.item, layers, withOverrides = false).isEmpty()) return
                report(item, BoardCheck.DIFFERS_FROM_LIBRARY, "Footprint '$name' does not match copy in library '$library'", desk)
                return
            }
            Lookup.NoLibrary -> "The current configuration does not include the footprint library '$library'"
            Lookup.Disabled -> "The footprint library '$library' is not enabled in the current configuration"
            is Lookup.Unreadable -> "The footprint library '$library' was not found at '${found.address}'"
            Lookup.NoItem -> "Footprint '$name' not found in library '$library'"
        }
        report(item, BoardCheck.NOT_IN_LIBRARY, missing, desk)
    }

    private fun report(item: FootprintItem, check: BoardCheck, message: String, desk: Desk) =
        desk.report(check, listOf(item), Place(item.box.center), message = message)
}
