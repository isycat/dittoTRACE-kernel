package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardDrawing
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.Pad
import dittotrace.board.ReferencePoint
import dittotrace.board.Zone

/** What this footprint is made of on a board of its own, to be changed there. Its fields and all else about it are not on it. */
fun Footprint.asBoard(): Board = Board().edited {
    for (item in drawings + pads + points + zones + groups + constraints) add(item)
}

/** This footprint made of what is on [board] instead. */
fun Footprint.madeOf(board: Board): Footprint = copy(
    drawings = board.all<BoardDrawing>().toList(),
    pads = board.all<Pad>().toList(),
    points = board.all<ReferencePoint>().toList(),
    zones = board.all<Zone>().toList(),
    groups = board.all<Group>().toList(),
    constraints = board.all<Constraint>().toList(),
)
