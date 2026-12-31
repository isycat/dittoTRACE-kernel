package dittotrace.board

import dittotrace.model.Table
import kotlin.jvm.JvmInline

/** Names an item of a board: one of [Board.items] by its [handle], or [index] in one of the lists of the footprint there. */
@JvmInline
value class ItemKey private constructor(private val packed: Long) : Comparable<ItemKey> {
    constructor(handle: Int, part: Part = Part.WHOLE, index: Int = 0) : this(
        handle.toLong() shl HANDLE_SHIFT or (part.ordinal.toLong() shl PART_SHIFT) or index.toLong(),
    )

    enum class Part { WHOLE, PAD, FIELD, DRAWING, ZONE, POINT }

    val handle: Int get() = (packed shr HANDLE_SHIFT).toInt()
    val part: Part get() = Part.entries[(packed shr PART_SHIFT).toInt() and PART_MASK]
    val index: Int get() = packed.toInt() and INDEX_MASK

    override fun compareTo(other: ItemKey): Int = packed.compareTo(other.packed)

    override fun toString(): String = if (part == Part.WHOLE) "$handle" else "$handle.$part.$index"

    private companion object {
        const val HANDLE_SHIFT = 32
        const val PART_SHIFT = 28
        const val PART_MASK = 15
        const val INDEX_MASK = (1 shl PART_SHIFT) - 1
    }
}

/** The item [key] names, as the board has it: what is in a footprint is in the frame of that. */
fun Table<BoardItem>.find(key: ItemKey): BoardItem? {
    val item = find(key.handle)
    if (key.part == ItemKey.Part.WHOLE) return item
    val footprint = item as? Footprint ?: return null
    return when (key.part) {
        ItemKey.Part.PAD -> footprint.pads.getOrNull(key.index)
        ItemKey.Part.FIELD -> footprint.fields.getOrNull(key.index)?.text
        ItemKey.Part.DRAWING -> footprint.drawings.getOrNull(key.index)
        ItemKey.Part.ZONE -> footprint.zones.getOrNull(key.index)
        else -> footprint.points.getOrNull(key.index)
    }
}
