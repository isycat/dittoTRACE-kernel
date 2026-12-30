package dittotrace.bench

import dittotrace.board.Board
import dittotrace.board.checks.FootprintLibraries
import dittotrace.board.sync.boardNetlist
import dittotrace.board.sync.updated
import dittotrace.model.Lookup
import dittotrace.netlist.Netlist
import dittotrace.netlist.NetlistSource
import dittotrace.schematic.connectivity.Connectivity

/** What an app does a moment after each edit: to look what a board has otherwise than its schematic. */
internal fun compareCases(design: Design): List<Case> {
    val none = FootprintLibraries { Lookup.NoItem }
    val netlist by lazy {
        val schematic = design.schematic()
        NetlistSource(schematic, Connectivity(StillWorld).update(schematic, ""), StillWorld).boardNetlist()
    }
    val board: Board by lazy { design.board().updated(netlist, none).board }
    return listOf(
        Case("board compare after edit") {
            val moved = board.stepped();
            { moved.updated(netlist, none) }
        },
        Case("board compare after a wire was moved") {
            val other = netlist.withPinMoved()
            check(board.nets.size > 0);
            { board.updated(other, none) }
        },
    )
}

/** This with a pin of its largest net on the next. */
private fun Netlist.withPinMoved(): Netlist {
    val (from, to) = nets.sortedByDescending { it.nodes.size }
    val pin = from.nodes.first()
    return copy(
        nets = nets.map { net ->
            when (net) {
                from -> net.copy(nodes = net.nodes - pin)
                to -> net.copy(nodes = net.nodes + pin)
                else -> net
            }
        },
    )
}
