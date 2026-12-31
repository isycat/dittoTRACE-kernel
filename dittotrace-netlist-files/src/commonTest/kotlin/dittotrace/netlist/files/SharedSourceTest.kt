package dittotrace.netlist.files

import dittotrace.netlist.NetlistUse
import dittotrace.netlist.netlist
import dittotrace.work.mapInParallel
import kotlin.test.Test
import kotlin.test.assertEquals

/** What several threads make from one source at the same time, as when a design opens. */
class SharedSourceTest {
    @Test
    fun netlistsAreAsFromASourceOfTheirOwn() {
        val schematic = kicadSchematic("netlists/video/video")
        val alone = schematic.source().netlist(NetlistUse.BOARD)
        repeat(ROUNDS) {
            val shared = schematic.source()
            for (made in mapInParallel(THREADS) { shared.netlist(NetlistUse.BOARD) }) assertEquals(alone, made)
        }
    }

    private companion object {
        const val ROUNDS = 5
        const val THREADS = 4
    }
}
