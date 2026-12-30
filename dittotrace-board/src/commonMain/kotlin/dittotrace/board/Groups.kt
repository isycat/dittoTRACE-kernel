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
    /** The generator with the nets that it is about called what [newName] says. */
    fun withNets(newName: (String) -> String): Generator {
        val changed = NET_NAMES.mapNotNull { key ->
            val old = (values[key] as? Text)?.text?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            newName(old).takeIf { it != old }?.let { key to Text(it) }
        }
        return if (changed.isEmpty()) this else copy(values = values + changed)
    }

    data class Template(val name: String, val item: BoardItem)

    sealed interface Value

    data class Number(val value: Double) : Value

    data class Flag(val value: Boolean) : Value

    data class Place(val at: Point) : Value

    data class Path(val line: Polyline) : Value

    data class Cells(val cells: List<Point>) : Value

    data class Text(val text: String) : Value

    companion object {
        /** The type of the vias that together go through more layers than one could. */
        const val VIA_STACK: String = "via_stack"

        /** The type of a field of vias. */
        const val VIA_STITCH: String = "via_stitch"

        /** The type of the turns that give a track its length. */
        const val TUNING_PATTERN: String = "tuning_pattern"

        /** The value that names the net of the vias. */
        const val NET: String = "net_name"

        /** The value that names the net that the vias stand around. */
        const val GUARDED_NET: String = "guarded_net_name"

        /** The value that names the layer that a stack of vias starts on. */
        const val FIRST_LAYER: String = "start_layer"

        /** The value that names the layer that a stack of vias ends on. */
        const val LAST_LAYER: String = "end_layer"
        internal val LAYERS = setOf(FIRST_LAYER, LAST_LAYER)
        private val NET_NAMES = listOf(NET, GUARDED_NET)
    }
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

    /** Whether this holds a gap to a whole line, circle or arc, and not how far two places are apart. */
    val isGap: Boolean get() = kind == Kind.FIXED_LENGTH && members.size == 2 && members.any { it.anchor == Anchor.WHOLE }

    /** Whether KiCad has something like it: neither gaps, nor distances along one axis, nor offsets, nor anything about the [ORIGIN]. */
    val isInKicad: Boolean get() = !isGap && kind !in UNKNOWN_TO_KICAD && members.none { it.id == ORIGIN }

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

        /** How far two places are apart from left to right. */
        HORIZONTAL_DISTANCE(hasLength = true),

        /** How far two places are apart up and down. */
        VERTICAL_DISTANCE(hasLength = true),

        /** How far the first line, circle or arc, a copy, is off the second, along it or round the same centre. */
        OFFSET(hasLength = true),
    }

    /** The part of an item that a constraint is about. */
    enum class Anchor { WHOLE, START, END, MID, CENTER, RADIUS, VERTEX }

    /** A part of the item [id]; [index] says which corner a [Anchor.VERTEX] is. */
    data class Member(val id: Uuid, val anchor: Anchor = Anchor.WHOLE, val index: Int = 0)

    companion object {
        /** What a constraint names for the point that a board counts from. It is no item, has only a [Anchor.CENTER], and stays. */
        val ORIGIN: Uuid = Uuid(0, 1)
        private val UNKNOWN_TO_KICAD = setOf(Kind.HORIZONTAL_DISTANCE, Kind.VERTICAL_DISTANCE, Kind.OFFSET)
    }
}

/** The handles of the items [ids] and of all that is in the groups and generators among them, each once. */
fun Board.withMembers(ids: Collection<Uuid>): Set<Int> {
    val found = LinkedHashSet<Int>()
    val left = ArrayDeque(ids)
    while (left.isNotEmpty()) {
        val handle = handles[left.removeFirst()] ?: continue
        if (found.add(handle)) left += items[handle].members
    }
    return found
}

/** Whether the item at [handle] or anything in the group that it is can not move. What is locked in a footprint moves with that. */
fun Board.isHeld(handle: Int): Boolean = withMembers(listOf(items[handle].id)).any { items[it].isLocked }

/** The items that a group or a generator is made of; none for anything else. */
val BoardItem.members: List<Uuid> get() = when (this) {
    is Group -> members
    is Generator -> members
    else -> emptyList()
}
