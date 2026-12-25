package dittotrace.board.handles

import dittotrace.board.BoardItem
import dittotrace.board.Generator
import dittotrace.geometry.outline
import dittotrace.handles.ItemHandles
import dittotrace.handles.OutlineHandles

/** The handles of the outline of a field of vias. */
internal fun Generator.stitchedOutline(): ItemHandles<BoardItem>? {
    if (type != Generator.VIA_STITCH) return null
    val line = (values[OUTLINE] as? Generator.Path)?.line?.takeIf { it.size > 0 } ?: return null
    return OutlineHandles(listOf(line)) { copy(values = values + (OUTLINE to Generator.Path(it.outline))) }
}

private const val OUTLINE = "outline"
