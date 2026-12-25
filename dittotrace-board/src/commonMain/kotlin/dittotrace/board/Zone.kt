package dittotrace.board

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.RowIndex
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.displayOrder

/** An area that is filled with copper, or for which rules hold where it has a [rule]. */
data class Zone(
    override val id: Uuid,
    /** The outline with the holes in it; null where a file gives none. */
    val outline: Polygon?,
    override val layers: LayerSet,
    override val net: Int = Nets.NONE,
    val name: String = "",
    /** The zone of the higher priority is filled where two meet. */
    val priority: Int = 0,
    val style: ZoneStyle = ZoneStyle(),
    val rule: RuleArea? = null,
    /** What the zone widens, where it is a teardrop that was made for it. */
    val teardrop: Teardrop? = null,
    /** Where the pattern of hatched fills starts, by layer. */
    val hatchOffsets: Map<Layer, Point> = emptyMap(),
    val isFilled: Boolean = false,
    val fills: Map<Layer, ZoneFill> = emptyMap(),
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : NetItem {
    enum class Teardrop { AT_PAD, AT_TRACK_END }

    val isOnCopper: Boolean get() = layers.intersects(LayerSet.ALL_COPPER)

    /** The zone with this [style]. Thieving copper is on no net and on one layer, so it loses its net and all layers but the first. */
    fun withStyle(style: ZoneStyle): Zone {
        if (style.mode != ZoneStyle.Mode.THIEVING || (net == Nets.NONE && layers.size <= 1)) return copy(style = style)
        val first = layers.displayOrder().first()
        return copy(style = style, net = Nets.NONE, layers = LayerSet.of(first), fills = fills.filterKeys { it == first })
    }
}

/** The copper of a zone on one layer. The polygons numbered in [islands] join nothing. */
class ZoneFill private constructor(val polygons: PolygonSet, val islands: Set<Int>, pieces: Lazy<List<Piece>>) {
    constructor(polygons: PolygonSet, islands: Set<Int> = emptySet()) :
        this(polygons, islands, lazy(LazyThreadSafetyMode.PUBLICATION) { polygons.polygons.map { Piece(PolygonSet(mutableListOf(it))) } })

    /** Each polygon on its own. */
    val pieces: List<Piece> by pieces

    /** One polygon of a fill, with what is worked out of it once. */
    class Piece(val area: PolygonSet) {
        val index: RowIndex by lazy { RowIndex(area) }
    }

    /** The fill of the same zone that came after this one. It shares the pieces that are still there. */
    fun next(polygons: PolygonSet, islands: Set<Int>): ZoneFill {
        if (polygons === this.polygons && islands == this.islands) return this
        val known = pieces.associateBy { it.area.polygons[0] }
        val all = polygons.polygons.map { known[it] ?: Piece(PolygonSet(mutableListOf(it))) }
        return ZoneFill(polygons, islands, lazyOf(all))
    }
}

/** How a zone is filled. */
data class ZoneStyle(
    val clearance: Int = 500_000,
    /** No part of the fill is narrower. */
    val minWidth: Int = 250_000,
    val padJoin: ZoneJoin = ZoneJoin.SPOKES,
    val thermalGap: Int = 500_000,
    val spokeWidth: Int = 500_000,
    val corners: Corners = Corners.SHARP,
    /** The size of the corners where they are not sharp. */
    val cornerRadius: Int = 0,
    val islands: Islands = Islands.REMOVE,
    /** The area below which [Islands.REMOVE_SMALL] removes one, in square nanometres. */
    val minIslandArea: Long = 10_000_000_000_000,
    val mode: Mode = Mode.SOLID,
    val hatch: Hatch = Hatch(),
    val thieving: Thieving = Thieving(),
    val edge: Edge = Edge.HATCHED,
    val edgePitch: Int = 500_000,
) {
    enum class Corners { SHARP, CHAMFERED, ROUND }

    enum class Islands { REMOVE, KEEP, REMOVE_SMALL }

    enum class Mode { SOLID, HATCH, THIEVING }

    /** How the outline is shown. */
    enum class Edge { PLAIN, FULLY_HATCHED, HATCHED }

    /** A net of lines. */
    data class Hatch(
        val width: Int = 1_000_000,
        val gap: Int = 1_500_000,
        val angle: Angle = Angle.ZERO,
        val smoothing: Int = 0,
        val smoothingValue: Double = 0.1,
        /** Holes smaller than this part of a full one are filled. */
        val minHoleRatio: Double = 0.15,
        /** Whether the border is as wide as the lines, and not [minWidth]. */
        val hasWideBorder: Boolean = true,
    )

    /** Copper that is on no net and evens out the plating. */
    data class Thieving(
        val pattern: Pattern = Pattern.DOTS,
        val size: Int = 500_000,
        val gap: Int = 1_000_000,
        val lineWidth: Int = 300_000,
        val isStaggered: Boolean = false,
        val angle: Angle = Angle.ZERO,
    ) {
        enum class Pattern { DOTS, SQUARES, HATCH }
    }
}

/** What may not be in an area, and which footprints are to be placed in it. */
data class RuleArea(
    val forbidsTracks: Boolean = true,
    val forbidsVias: Boolean = true,
    val forbidsPads: Boolean = true,
    val forbidsFills: Boolean = false,
    val forbidsFootprints: Boolean = false,
    val placesFootprints: Boolean = false,
    val source: PlacementSource = PlacementSource.Sheet(""),
    val repetition: Repetition? = null,
) {
    /** Whether the area keeps anything out. */
    val forbidsAnything: Boolean get() = forbidsTracks || forbidsVias || forbidsPads || forbidsFills || forbidsFootprints

    /** Which footprints belong in the area. */
    sealed interface PlacementSource {
        val name: String

        data class Sheet(override val name: String) : PlacementSource

        data class ComponentClass(override val name: String) : PlacementSource

        data class OfGroup(override val name: String) : PlacementSource
    }

    /** Areas that share a [link] have the same layout, each repeated from its own anchor. */
    data class Repetition(val link: Uuid, val options: RepeatOptions = RepeatOptions())
}

/** What of the layout of one part of a board is repeated for others. */
data class RepeatOptions(
    val placement: Boolean = true,
    val routing: Boolean = true,
    /** Whether routing that is on none of the pads' nets is left out. */
    val onlyConnectedRouting: Boolean = false,
    val otherItems: Boolean = true,
    /** Whether what belongs to each copy is put in a group. */
    val groupsItems: Boolean = false,
    val lockedItems: Boolean = true,
    /** The footprint that the others are placed from. */
    val anchor: Uuid? = null,
)
