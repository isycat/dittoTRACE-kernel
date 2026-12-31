package dittotrace.board.generators

import dittotrace.board.Generator
import dittotrace.board.Generator.Cells
import dittotrace.board.Generator.Number
import dittotrace.board.Generator.Path
import dittotrace.board.Generator.Text
import dittotrace.board.Via
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.toList

/** A field of vias in [outline] that ties the zones of one net together on all layers, or that fences in the tracks of another. */
data class ViaStitch(
    val outline: Polyline,
    /** The net of the vias. */
    val net: String,
    /** How far the vias are from each other, or null for the usual pitch. */
    val pitch: Int? = null,
    val layout: Layout = Layout.GRID,
    /** The net whose tracks get a fence. Without one the vias fill the outline. */
    val guardedNet: String? = null,
    /** What the vias are like. The usual via of the board stands in for one that is missing. */
    val via: Via? = null,
    /** Which of the ways to scatter vias is taken. */
    val seed: Int = 0,
    /** How far the grid is off the origin of the board. */
    val gridShift: Point = Point.ZERO,
    /** Places of the grid that stay empty: columns and rows. */
    val emptyCells: Set<Point> = emptySet(),
    /** Places that stay empty where the vias are not on a grid. */
    val emptyPlaces: Set<Point> = emptySet(),
) {
    enum class Layout { GRID, STAGGERED, SCATTERED }

    val isGuard: Boolean get() = guardedNet != null
    val hasGrid: Boolean get() = !isGuard && layout != Layout.SCATTERED

    /** The same field in another [layout]. Places that were to stay empty mean nothing there. */
    fun withLayout(layout: Layout): ViaStitch = if (layout == this.layout) this else full().copy(layout = layout)

    /** The same field as a fence around the tracks of [net], or filled where that is null. */
    fun guarding(net: String?): ViaStitch = if ((net == null) == !isGuard) copy(guardedNet = net) else full().copy(guardedNet = net)

    /** The same field without places that stay empty. */
    fun full(): ViaStitch = copy(emptyCells = emptySet(), emptyPlaces = emptySet())

    /** The same field with no via at [p]. */
    fun without(p: Point): ViaStitch = if (hasGrid) copy(emptyCells = emptyCells + cell(p)) else copy(emptyPlaces = emptyPlaces + p)

    /** The same field with a via at [p] again. */
    fun with(p: Point): ViaStitch = if (hasGrid) copy(emptyCells = emptyCells - cell(p)) else copy(emptyPlaces = emptyPlaces - p)

    /** Which via of the field is nearest to [p]: a column and row of the grid, or a place where there is none. */
    internal fun cell(p: Point): Point {
        if (!hasGrid) return p
        val pitch = pitch ?: 1
        val row = nearest(p.y - gridShift.y, pitch)
        return Point(nearest(p.x - gridShift.x - shiftOfRow(row, pitch), pitch), row)
    }

    private fun nearest(length: Int, pitch: Int) = if (length >= 0) (length + pitch / 2) / pitch else -((-length + pitch / 2) / pitch)

    /** The middle of the via that [cell] names. */
    internal fun place(cell: Point): Point {
        if (!hasGrid) return cell
        val pitch = pitch ?: 1
        return Point(cell.x * pitch + gridShift.x + shiftOfRow(cell.y, pitch), cell.y * pitch + gridShift.y)
    }

    /** Whether the via of [cell] is to be left out. A fence has no fixed places, so there those close to an empty one count too. */
    internal fun isEmptyAt(cell: Point): Boolean {
        if (hasGrid) return cell in emptyCells
        if (!isGuard) return cell in emptyPlaces
        val reach = (pitch ?: 1) / REACH_SHARE
        return emptyPlaces.any { it.squaredDistanceTo(cell) < reach.toLong() * reach }
    }

    /** What [old], or a new generator with its values, is with the values of this field. */
    fun addTo(old: Generator): Generator = old.copy(
        type = TYPE,
        templates = listOfNotNull(via?.let { Generator.Template("via", it) }),
        values = old.values - OPTIONAL + buildMap {
            put("pitch", (pitch ?: 0).asNumber())
            put("layout", Number(layout.ordinal.toDouble()))
            put("mode", Number(if (isGuard) 1.0 else 0.0))
            put("seed", Number(seed.toDouble()))
            put("origin_offset_x", gridShift.x.asNumber())
            put("origin_offset_y", gridShift.y.asNumber())
            if (net.isNotEmpty()) put(Generator.NET, Text(net))
            if (!guardedNet.isNullOrEmpty()) put(Generator.GUARDED_NET, Text(guardedNet))
            if (emptyCells.isNotEmpty()) put("excluded_grid_cells", Cells(emptyCells.sorted()))
            if (emptyPlaces.isNotEmpty()) put("excluded_positions", Path(Polyline().also { emptyPlaces.sorted().forEach(it::add) }))
            if (outline.size > 0) put("outline", Path(outline.copy().also { it.isClosed = false }))
        },
    )

    companion object {
        const val TYPE: String = Generator.VIA_STITCH
        const val NAME: String = "Via Stitching"
        private const val REACH_SHARE = 4
        private val OPTIONAL = setOf(Generator.NET, Generator.GUARDED_NET, "excluded_grid_cells", "excluded_positions", "outline")

        /** The field that [generator] makes, or null where it makes something else. */
        fun of(generator: Generator): ViaStitch? = if (generator.type != TYPE) {
            null
        } else {
            with(generator) {
                ViaStitch(
                    outline = path("outline")?.copy()?.also { it.isClosed = true } ?: Polyline(),
                    net = text(Generator.NET).orEmpty(),
                    pitch = length("pitch")?.takeIf { it > 0 },
                    layout = Layout.entries.getOrNull(number("layout")?.toInt() ?: 0) ?: Layout.GRID,
                    guardedNet = if (number("mode")?.toInt() == 1) text(Generator.GUARDED_NET).orEmpty() else null,
                    via = templates.firstNotNullOfOrNull { it.item as? Via },
                    seed = number("seed")?.toInt() ?: 0,
                    gridShift = Point(length("origin_offset_x") ?: 0, length("origin_offset_y") ?: 0),
                    emptyCells = (values["excluded_grid_cells"] as? Cells)?.cells.orEmpty().toSet(),
                    emptyPlaces = path("excluded_positions")?.points?.toList().orEmpty().toSet(),
                )
            }
        }
    }
}

internal fun ViaStitch.shiftOfRow(row: Int, pitch: Int): Int = if (layout == ViaStitch.Layout.STAGGERED && row and 1 == 1) pitch / 2 else 0

/** This on the grid that the [vias] are on, which may have been moved since the field was made. */
internal fun ViaStitch.onGridOf(vias: List<Via>): ViaStitch {
    val pitch = pitch ?: return this
    val moved = vias.find { place(cell(it.at)) != it.at } ?: return this
    val y = moved.at.y.mod(pitch)
    val row = (moved.at.y - y) / pitch
    return copy(gridShift = Point((moved.at.x - shiftOfRow(row, pitch)).mod(pitch), y))
}

internal fun ViaStitch.hasGridOf(other: ViaStitch): Boolean = layout == other.layout && isGuard == other.isGuard && pitch == other.pitch
