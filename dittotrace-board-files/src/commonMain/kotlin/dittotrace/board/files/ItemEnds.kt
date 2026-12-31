package dittotrace.board.files

import dittotrace.board.BoardItem
import dittotrace.files.flag
import dittotrace.files.id
import dittotrace.files.properties
import dittotrace.syntax.SyntaxWriter

internal fun SyntaxWriter.lockedFlag(item: BoardItem) {
    if (item.isLocked) flag("locked", true)
}

/** Writes what most items end with. */
internal fun SyntaxWriter.ending(item: BoardItem) {
    id(item.id)
    properties(item.properties)
}
