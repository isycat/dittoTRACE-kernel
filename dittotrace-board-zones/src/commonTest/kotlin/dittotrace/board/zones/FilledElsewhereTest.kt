package dittotrace.board.zones

import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.board.withCopperOf
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FilledElsewhereTest {
    @Test
    fun copperFromAnotherProgramIsThatOfThisOne() {
        for (name in listOf("notched_zones", "issue22010/issue22010")) {
            val board = kicadBook(name).facts.board
            val here = ZoneFiller(kicadBook(name)).fill().board
            val known = board.withCopperOf(readBoard(writeBoard(here)).value)
            assertContentEquals(writeBoard(here), writeBoard(known), name)
            var areas = 0
            board.items.forEach { handle, item ->
                if (item is Zone) {
                    areas++
                } else if (item !is Via) {
                    assertSame(item.id, known.items[handle].id)
                }
            }
            assertTrue(areas > 0)
        }
    }
}
