package dittotrace.schematic.editing

import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Schematic
import dittotrace.schematic.connectionPoints

/** What of items is brought in line. */
enum class Alignment { LEFT, CENTER, RIGHT, TOP, MIDDLE, BOTTOM }

/** An item or a group that moves as one. */
private class Block(val handle: Int, val box: Box, val isLocked: Boolean, val isWired: Boolean)

/**
 * Brings [items] in line with [target], or else with one that is locked, or with the one that is farthest to the side that
 * they go to. What has pins moves by whole steps of the [grid].
 */
data class AlignItems(
    override val path: String,
    val items: Set<Int>,
    val alignment: Alignment,
    override val seed: Uuid,
    val target: Int? = null,
    val grid: Point = Point(12700, 12700),
    val wires: WireMoves = WireMoves(),
) : SheetCommand {
    override val name get() = "Align"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        val missing = items.filter { draft.find(it) == null }
        if (missing.isNotEmpty()) return Outcome.Refused("Some items are not on the sheet", missing)
        val view = schematic.viewOf(path) ?: return Outcome.Refused("No sheet shows $path")
        val inGroups = items.flatMapTo(HashSet()) { draft.withMembers(setOf(it)) - it }
        val blocks = (items - inGroups).map { handle ->
            val all = draft.withMembers(setOf(handle))
            Block(
                handle,
                all.fold(Box.EMPTY) { box, member -> box.merged(view.box(member)) },
                all.any { draft[it].isLocked },
                all.any { draft.file.connectionPoints(draft[it]).isNotEmpty() },
            )
        }.filter { !it.box.isEmpty }
        val goal = goalOf(blocks) ?: return null
        val moves = blocks.filter { !it.isLocked }.associate { it.handle to step(goal - valueOf(it.box), it.isWired) }
        return MoveItems(path, moves.filterValues { it != Point.ZERO }, seed, wires).edit(draft, schematic)
    }

    private fun goalOf(blocks: List<Block>): Int? {
        val block = blocks.find { it.handle == target } ?: farthest(blocks.filter { it.isLocked }) ?: farthest(blocks)
        return block?.let { valueOf(it.box) }
    }

    private fun farthest(blocks: List<Block>) = when (alignment) {
        Alignment.RIGHT, Alignment.BOTTOM -> blocks.maxByOrNull { valueOf(it.box) }
        else -> blocks.minByOrNull { valueOf(it.box) }
    }

    private fun valueOf(box: Box) = when (alignment) {
        Alignment.LEFT -> box.left
        Alignment.CENTER -> box.center.x
        Alignment.RIGHT -> box.right
        Alignment.TOP -> box.top
        Alignment.MIDDLE -> box.center.y
        Alignment.BOTTOM -> box.bottom
    }

    private fun step(by: Int, isWired: Boolean): Point {
        val isAcross = alignment <= Alignment.RIGHT
        val point = if (isAcross) Point(by, 0) else Point(0, by)
        return if (isWired) Grid(grid).nearest(point) else point
    }
}
