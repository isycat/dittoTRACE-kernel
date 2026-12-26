package dittotrace.board.fabrication

import dittotrace.board.Board
import dittotrace.board.view.BoardOutline
import dittotrace.geometry.Point

/** Where the files of a board count places from. All files that go to one maker need the same. */
enum class StartPoint {
    /** The corner of the sheet that the board is drawn on. */
    SHEET,

    /** The point that the board sets for its drill and placement files. */
    BOARD_ORIGIN,

    /** The bottom left of the outline of the board, seen from the front, so that all places on it are positive. */
    BOTTOM_LEFT,
    ;

    /** The place on [board], which is that of the sheet where the board has no outline. */
    internal fun on(board: Board): Point = when (this) {
        SHEET -> Point.ZERO
        BOARD_ORIGIN -> board.setup.origin
        BOTTOM_LEFT -> {
            val area = BoardOutline.of(board).area
            if (area.polygons.isEmpty()) Point.ZERO else Point(area.box.left, area.box.bottom)
        }
    }
}
