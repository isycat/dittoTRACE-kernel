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
    return if (key.part == ItemKey.Part.WHOLE) item else (item as? Footprint)?.part(key)
}

private fun Footprint.part(key: ItemKey): BoardItem? = when (key.part) {
    ItemKey.Part.PAD -> pads.getOrNull(key.index)
    ItemKey.Part.FIELD -> fields.getOrNull(key.index)?.text
    ItemKey.Part.DRAWING -> drawings.getOrNull(key.index)
    ItemKey.Part.ZONE -> zones.getOrNull(key.index)
    else -> points.getOrNull(key.index)
}

/** The item [key] names while the table changes. */
fun Table.Editor<BoardItem>.itemAt(key: ItemKey): BoardItem? {
    val item = get(key.handle)
    return if (key.part == ItemKey.Part.WHOLE) item else (item as? Footprint)?.part(key)
}

/** Puts [item] where [key] says, in the frame of the footprint where that is in one. It has to be of the kind that is there. */
fun Table.Editor<BoardItem>.replace(key: ItemKey, item: BoardItem) {
    val whole = get(key.handle)
    set(key.handle, if (key.part == ItemKey.Part.WHOLE) item else (whole as Footprint).with(key, item))
}

private fun Footprint.with(key: ItemKey, item: BoardItem): Footprint {
    fun <T> List<T>.with(new: T) = mapIndexed { i, old -> if (i == key.index) new else old }
    return when (key.part) {
        ItemKey.Part.PAD -> copy(pads = pads.with(item as Pad))
        ItemKey.Part.FIELD -> copy(fields = fields.with(fields[key.index].copy(text = item as BoardText)))
        ItemKey.Part.DRAWING -> copy(drawings = drawings.with(item as BoardDrawing))
        ItemKey.Part.ZONE -> copy(zones = zones.with(item as Zone))
        else -> copy(points = points.with(item as ReferencePoint))
    }
}
