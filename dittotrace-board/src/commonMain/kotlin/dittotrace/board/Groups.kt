package dittotrace.board

import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid

/** Items that are selected and moved together. */
data class Group(
    override val id: Uuid,
    val name: String,
    val members: List<Uuid>,
    /** The design block the items were placed from. */
    val source: LibraryId? = null,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : BoardItem {
    override val layers: LayerSet get() = LayerSet.NONE
}

/** Items that a rule makes and makes anew when its values change, such as the turns that tune the length of a track. */
data class Generator(
    override val id: Uuid,
    val type: String,
    val name: String,
    override val layer: Layer,
    val values: Map<String, Value>,
    val templates: List<Template> = emptyList(),
    val members: List<Uuid> = emptyList(),
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LayerItem {
    data class Template(val name: String, val item: BoardItem)

    sealed interface Value

    data class Number(val value: Double) : Value

    data class Flag(val value: Boolean) : Value

    data class Place(val at: Point) : Value

    data class Path(val line: Polyline) : Value

    data class Cells(val cells: List<Point>) : Value

    data class Text(val text: String) : Value
}

/** What the geometry of some items has to fulfil. */
data class Constraint(
    override val id: Uuid,
    val kind: Kind,
    val members: List<Member>,
    /** A length or an angle in degrees, where the kind has one. */
    val value: Double? = null,
    /** Whether the constraint moves items, and does not only measure them. */
    val isDriving: Boolean = true,
    override val properties: Map<String, String> = emptyMap(),
) : BoardItem {
    override val isLocked: Boolean get() = false
    override val layers: LayerSet get() = LayerSet.NONE

    enum class Kind(val hasLength: Boolean = false, val hasAngle: Boolean = false) {
        COINCIDENT,
        HORIZONTAL,
        VERTICAL,
        PARALLEL,
        PERPENDICULAR,
        COLLINEAR,
        SYMMETRIC,
        EQUAL_LENGTH,
        EQUAL_RADIUS,
        POINT_ON_LINE,
        MIDPOINT,
        FIXED_POSITION,
        FIXED_LENGTH(hasLength = true),
        CONCENTRIC,
        FIXED_RADIUS(hasLength = true),
        ANGULAR_DIMENSION(hasAngle = true),
        TANGENT,
        ARC_ANGLE(hasAngle = true),
    }

    /** The part of an item that a constraint is about. */
    enum class Anchor { WHOLE, START, END, MID, CENTER, RADIUS, VERTEX }

    /** A part of the item [id]; [index] says which corner a [Anchor.VERTEX] is. */
    data class Member(val id: Uuid, val anchor: Anchor = Anchor.WHOLE, val index: Int = 0)
}
