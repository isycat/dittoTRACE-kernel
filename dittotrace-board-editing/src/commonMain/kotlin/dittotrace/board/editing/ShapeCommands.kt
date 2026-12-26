package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.ItemKey
import dittotrace.model.Command
import dittotrace.model.Layer
import dittotrace.model.Outcome
import dittotrace.model.Uuid

/** Says which of [handles] are not on the board, are locked or are not drawn shapes. Null where all are shapes to be changed. */
private fun Board.refusalOfShapes(handles: Collection<Int>): Outcome.Refused? {
    refusal(handles)?.let { return it }
    val others = handles.filter { items[it] !is BoardShape }
    return if (others.isEmpty()) null else Outcome.Refused("Some items are not shapes", others)
}

/** Makes the corners between lines of [style]. Rectangles and polygons become lines. It is refused where no corner can be made. */
data class ChangeCorners(val shapes: List<Int>, val style: CornerStyle, val seed: Uuid) : Command<Board> {
    override val name get() = when (style) {
        is CornerStyle.Round -> "Fillet Lines"
        is CornerStyle.Cut -> "Chamfer Lines"
        is CornerStyle.Dogbone -> "Dogbone Corners"
    }

    override fun applyTo(design: Board): Outcome<Board> {
        design.refusalOfShapes(shapes)?.let { return it }
        val changed = design.withCorners(shapes, style, seed.toRandom())
        return if (changed.done == 0) Outcome.Refused("The shapes have no such corners", shapes) else Outcome.Done(changed.board)
    }
}

/** Draws two lines out to where they meet. */
data class ExtendLines(val first: Int, val second: Int) : Command<Board> {
    override val name get() = "Extend Lines to Meet"

    override fun applyTo(design: Board): Outcome<Board> {
        val lines = listOf(first, second)
        design.refusalOfShapes(lines)?.let { return it }
        val met = design.withLinesMeeting(first, second) ?: return Outcome.Refused("The lines never meet, or do so already", lines)
        return Outcome.Done(met)
    }
}

/** Makes one area of shapes, which looks as the first of them. */
data class MergeShapes(val shapes: List<Int>, val merging: Merging, val seed: Uuid) : Command<Board> {
    override val name get() = when (merging) {
        Merging.UNION -> "Merge Polygons"
        Merging.DIFFERENCE -> "Subtract Polygons"
        Merging.INTERSECTION -> "Intersect Polygons"
    }

    override fun applyTo(design: Board): Outcome<Board> {
        design.refusalOfShapes(shapes)?.let { return it }
        val merged = design.withMerged(shapes, merging, seed.toRandom()) ?: return Outcome.Refused("It takes two areas", shapes)
        return Outcome.Done(merged.board)
    }
}

/** Joins open lines, arcs and curves whose ends are nearer to each other than [reach]. */
data class JoinShapes(val shapes: List<Int>, val reach: Int) : Command<Board> {
    override val name get() = "Heal Shapes"

    override fun applyTo(design: Board): Outcome<Board> =
        design.refusalOfShapes(shapes) ?: design.orSame(design.withShapesJoined(shapes, reach))
}

/** Draws lines around shapes and pads. It is refused where none of them can have such lines. */
data class DrawOutset(val items: List<ItemKey>, val outset: Outset, val seed: Uuid) : Command<Board> {
    override val name get() = "Create Outset"

    override fun applyTo(design: Board): Outcome<Board> {
        val handles = items.map { it.handle }.distinct()
        (if (outset.replacesShapes) design.refusal(handles) else design.missing(handles))?.let { return it }
        val drawn = design.withOutset(items, outset, seed.toRandom())
        return if (drawn.done == 0) Outcome.Refused("No lines can be drawn around the items", handles) else Outcome.Done(drawn.board)
    }
}

/** Makes lines of the outlines of shapes and zones, [width] wide where those have no width. */
data class ConvertToLines(val items: List<Int>, val kind: LineKind, val conversion: Conversion, val width: Int, val seed: Uuid) :
    Command<Board> {
    override val name get() = if (kind == LineKind.TRACKS) "Convert to Tracks" else "Convert to Lines"

    override fun applyTo(design: Board): Outcome<Board> = (if (conversion.keepsOriginals) design.missing(items) else design.refusal(items))
        ?: design.orSame(design.withLinesFrom(items, kind, conversion, seed.toRandom(), width))
}

/** Puts an arc beside a line, or an arc of the other kind over one that is a shape or a track. */
data class ConvertToArc(val item: Int, val seed: Uuid) : Command<Board> {
    override val name get() = "Convert to Arc"

    override fun applyTo(design: Board): Outcome<Board> = design.missing(listOf(item))
        ?: design.withArcFrom(item, seed.toRandom())?.let { Outcome.Done(it) }
        ?: Outcome.Refused("The item is neither a line nor an arc", listOf(item))
}

/** Changes a shape that was cut off or drawn out to where it meets others. */
data class ReshapeItem(val shape: Int, val change: ShapeChange.Done, val seed: Uuid) : Command<Board> {
    override val name get() = "Trim or Extend"

    override fun applyTo(design: Board): Outcome<Board> =
        design.refusalOfShapes(listOf(shape)) ?: design.orSame(design.withShapeChanged(shape, change, seed.toRandom()))
}

/** Takes away shapes without a size and those drawn twice, and makes rectangles of lines that are one where [mergesRectangles]. */
data class CleanShapes(val seed: Uuid, val mergesRectangles: Boolean = true) : Command<Board> {
    override val name get() = "Clean Graphics"

    override fun applyTo(design: Board): Outcome<Board> {
        val clean = design.withoutUselessShapes().first
        return design.orSame(if (mergesRectangles) clean.withRectanglesMerged(seed.toRandom()).first else clean)
    }
}

/** Takes away what is on [layer] only. */
data class ClearLayer(val layer: Layer) : Command<Board> {
    override val name get() = "Clear Layer"

    override fun applyTo(design: Board): Outcome<Board> = design.orSame(design.withoutItemsOn(layer))
}
