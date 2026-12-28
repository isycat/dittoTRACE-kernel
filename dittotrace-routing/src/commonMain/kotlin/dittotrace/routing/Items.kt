package dittotrace.routing

import dittotrace.board.Via
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Circle
import dittotrace.geometry.Disc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment

/** The kinds of routed things, as bits of a set. */
object Kinds {
    const val SOLID = 1
    const val LINE = 2
    const val SEGMENT = 8
    const val ARC = 16
    const val VIA = 32
    const val PAIR = 64
    const val HOLE = 128
    const val ANY = 0xffff
    const val TRACK = SEGMENT or ARC
}

/** What the router notes on things while it works, as bits of a set. */
object Marks {
    const val HEAD = 1
    const val VIOLATION = 1 shl 3
    const val LOCKED = 1 shl 4
    const val COUPLED = 1 shl 5
}

/** Nets that are not nets of the board. */
object NoNet {
    /** Of a thing that can have no net, such as a text or the edge. It keeps clear of everything. */
    const val NEVER = -1

    /** Of a track that starts where nothing is. It keeps clear of everything but its own kind. */
    const val LOOSE = -2
}

/**
 * Something the router keeps clear of or changes. Two are the same only when they are one object. Its place, net and size
 * never change once it is in a [World]; marks and ranks do.
 */
sealed class RoutedItem {
    abstract val kind: Int
    abstract val net: Int
    abstract val layers: LayerRange

    /** The thing on the board that this stands for, if it is as it is there. */
    open val parent: PlacedItem? get() = null

    /** The thing on the board that this came from, though it may have changed since. */
    open val source: PlacedItem? get() = parent

    /** The world this was put into, or null where it is in none or was taken out of it. */
    var home: World? = null
        internal set

    /** The number by which rules remember this, or 0. */
    internal var ruleId: Int = 0

    /** The number by which worlds find this. */
    internal var slot: Int = -1

    open var marks: Int = 0
    open var rank: Int = -1

    /** Whether tracks can start and end here. */
    open val isRoutable: Boolean get() = true

    /** Whether this stands for nothing real, but for a place where lines are not to be joined. */
    open val isVirtual: Boolean get() = false

    /** Whether this is a pad without a net that a track of any net can go to. */
    open val isFreePad: Boolean get() = false

    val isLocked: Boolean get() = marks and Marks.LOCKED != 0

    open val hole: Hole? get() = null

    /** Whether the shape is not the same on all [layers]. */
    open val hasShapePerLayer: Boolean get() = false

    abstract fun shape(layer: Int): Shape?

    open val anchorCount: Int get() = 0

    open fun anchor(index: Int): Point = Point.ZERO

    /** The world of the pad or via this belongs to, or its own. */
    open val owningWorld: World? get() = home

    fun isOf(kinds: Int): Boolean = kind and kinds != 0

    /** Whether a track can go on from here on [layer]. */
    internal fun leadsTo(layer: Int): Boolean = isOf(Kinds.VIA or Kinds.SOLID) && layer in layers

    open fun mark(marks: Int) {
        this.marks = marks
    }

    open fun unmark(marks: Int = -1) {
        this.marks = this.marks and marks.inv()
    }

    private val hulls = HullMemo()

    /** The outline that the middle of a track of no width keeps to, where it passes at [clearance]. It is not to be changed. */
    fun hull(clearance: Int, layer: Int, hasRing: Boolean = true): Polyline =
        hulls.get(clearance, if (hasShapePerLayer) layer else -1, hasRing) {
            buildHull(clearance, layer, hasRing)
        }

    protected open fun buildHull(clearance: Int, layer: Int, hasRing: Boolean): Polyline =
        shape(layer)?.let { hullOf(it, clearance) } ?: Polyline(closed = true)
}

/** The few hulls asked for last. */
private class HullMemo {
    private val keys = LongArray(COUNT) { NONE }
    private val hulls = arrayOfNulls<Polyline>(COUNT)
    private var next = 0

    inline fun get(clearance: Int, layer: Int, hasRing: Boolean, make: () -> Polyline): Polyline {
        val key = (clearance.toLong() shl Short.SIZE_BITS) or ((layer + 1L) shl 1) or (if (hasRing) 1L else 0L)
        for (i in 0 until COUNT) if (keys[i] == key) return hulls[i]!!
        val hull = make()
        keys[next] = key
        hulls[next] = hull
        next = (next + 1) % COUNT
        return hull
    }

    companion object {
        const val COUNT = 4
        const val NONE = -1L shl 62
    }
}

/** Tells things that came from each other from all others. */
class Lineage

/** A piece of a track, or a via: what the lines that are routed consist of. */
sealed class LinkedItem : RoutedItem() {
    /** What a changed copy of this keeps, so that the shover knows what the copy came from. */
    abstract val lineage: Lineage

    open val width: Int get() = 0
}

/** A straight piece of a track. */
class RoutedSegment(
    val segment: Segment,
    override val width: Int,
    override val layers: LayerRange,
    override val net: Int,
    override val source: PlacedItem? = null,
    override val parent: PlacedItem? = null,
    override val lineage: Lineage = Lineage(),
) : LinkedItem() {
    private val shape = ThickSegment(segment, width)

    override val kind: Int get() = Kinds.SEGMENT
    override val anchorCount: Int get() = 2
    override fun anchor(index: Int): Point = if (index == 0) segment.a else segment.b
    override fun shape(layer: Int): Shape = shape

    /** A copy with other ends. */
    fun between(a: Point, b: Point): RoutedSegment = RoutedSegment(Segment(a, b), width, layers, net, source, parent, lineage).also {
        it.marks = marks
        it.rank = rank
    }

    companion object {
        /** The piece of [line] that is [segment]. */
        fun of(line: Line, segment: Segment): RoutedSegment = RoutedSegment(segment, line.width, line.layers, line.net, line.source).also {
            it.marks = line.marks
            it.rank = line.rank
        }
    }
}

/** A piece of a track that is an arc. */
class RoutedArc(
    val arc: Arc,
    override val layers: LayerRange,
    override val net: Int,
    override val source: PlacedItem? = null,
    override val parent: PlacedItem? = null,
    override val lineage: Lineage = Lineage(),
) : LinkedItem() {
    override val kind: Int get() = Kinds.ARC
    override val width: Int get() = arc.width
    override val anchorCount: Int get() = 2
    override fun anchor(index: Int): Point = if (index == 0) arc.start else arc.end
    override fun shape(layer: Int): Shape = arc

    /** A copy that goes another way. */
    fun along(arc: Arc): RoutedArc = RoutedArc(arc, layers, net, source, parent, lineage).also {
        it.marks = marks
        it.rank = rank
    }

    companion object {
        /** The piece of [line] that is [arc]. */
        fun of(line: Line, arc: Arc): RoutedArc = RoutedArc(arc.withWidth(line.width), line.layers, line.net, line.source).also {
            it.marks = line.marks
            it.rank = line.rank
        }
    }
}

/** How a via is made, apart from where it is. */
data class ViaForm(
    /** The diameter, or those of the front, the layers between and the back, or that of each layer. */
    val diameters: List<Int>,
    val drill: Int,
    val layers: LayerRange,
    val mode: Mode = Mode.SAME,
    val kind: Via.Kind = Via.Kind.THROUGH,
    val holeLayers: LayerRange = layers,
    /** Whether the via has rings only on its outermost layers. */
    val joinsEndsOnly: Boolean = false,
    /** Whether the via keeps its net whatever it touches. */
    val isFree: Boolean = false,
) {
    enum class Mode { SAME, FRONT_INNER_BACK, PER_LAYER }

    /** Where in [diameters] that of [layer] is. */
    fun index(layer: Int): Int = when (mode) {
        Mode.SAME -> 0

        Mode.FRONT_INNER_BACK -> when (layer) {
            layers.start -> 0
            layers.end -> 2
            else -> if (layers.start + 1 < layers.end) 1 else 0
        }

        Mode.PER_LAYER -> if (layer in layers) layer - layers.start else 0
    }

    fun diameter(layer: Int): Int = diameters[index(layer)]

    /** A form with another diameter on [layer] and on those that share its shape. */
    fun withDiameter(layer: Int, diameter: Int): ViaForm =
        copy(diameters = diameters.mapIndexed { i, old -> if (i == index(layer)) diameter else old })

    /** One layer for each shape. */
    val shapeLayers: List<Int> get() = when (mode) {
        Mode.SAME -> listOf(0)
        Mode.FRONT_INNER_BACK -> listOf(0, 1, layers.end)
        Mode.PER_LAYER -> (layers.start..layers.end).toList()
    }
}

class RoutedVia(
    val at: Point,
    val form: ViaForm,
    override val net: Int,
    override val source: PlacedItem? = null,
    override val parent: PlacedItem? = null,
    override val lineage: Lineage = Lineage(),
    override val isVirtual: Boolean = false,
) : LinkedItem() {
    private val discs = form.diameters.map { Disc(Circle(at, it / 2)) }

    /** What rules are asked about in its place while it is not on the board. It is made once, as they are asked about it on each layer. */
    internal var standIn: PlacedItem? = null

    override val kind: Int get() = Kinds.VIA
    override val layers: LayerRange get() = form.layers
    override val hole: Hole? = if (isVirtual) null else Hole(Disc(Circle(at, form.drill / 2)), form.holeLayers, this)
    override val hasShapePerLayer: Boolean get() = form.mode != ViaForm.Mode.SAME
    override val anchorCount: Int get() = 1
    val drill: Int get() = form.drill

    override fun anchor(index: Int): Point = at
    override fun shape(layer: Int): Disc = discs[form.index(layer)]
    fun diameter(layer: Int): Int = form.diameter(layer)

    fun joins(layer: Int): Boolean = if (form.joinsEndsOnly) layer == layers.start || layer == layers.end else layer in layers

    /** One layer for each pair of shapes that this and [other] have. */
    internal fun shapeLayersWith(other: RoutedItem): Collection<Int> =
        if (other is RoutedVia) (form.shapeLayers + other.form.shapeLayers).toSet() else form.shapeLayers

    fun hasStackOf(other: RoutedVia): Boolean =
        form.shapeLayers == other.form.shapeLayers && form.shapeLayers.all { diameter(it) == other.diameter(it) }

    /** A copy elsewhere, or of another net or form. */
    fun with(
        at: Point = this.at,
        form: ViaForm = this.form,
        net: Int = this.net,
        lineage: Lineage = this.lineage,
        parent: PlacedItem? = this.parent,
    ): RoutedVia = RoutedVia(at, form, net, source, parent, lineage, isVirtual).also {
        it.marks = marks
        it.rank = rank
    }

    val handle: ViaHandle get() = ViaHandle(at, layers, net)

    override fun buildHull(clearance: Int, layer: Int, hasRing: Boolean): Polyline {
        val hole = hole
        val width = if (hole != null && !hasRing) form.drill / 2 * 2 else diameter(layer)
        return octagonAround(at, width, clearance)
    }

    companion object {
        /** A stand-in at a place where lines are not to be joined. */
        fun virtual(at: Point, layer: Int, diameter: Int, net: Int): RoutedVia =
            RoutedVia(at, ViaForm(listOf(diameter), diameter / 2, LayerRange.of(layer)), net, isVirtual = true)
    }
}

/** What finds a via again after the world has changed. */
data class ViaHandle(val at: Point, val layers: LayerRange, val net: Int)

/** Something the router leaves where it is: a pad, a text, a line of the edge. */
class Solid(
    val at: Point,
    private val shape: Shape?,
    override val layers: LayerRange,
    override val net: Int,
    override val parent: PlacedItem? = null,
    val anchors: List<Point> = emptyList(),
    val offset: Point = Point.ZERO,
    val rotation: Angle = Angle.ZERO,
    /** How long the signal goes on inside the part of the pad, and for how long. */
    val lengthInPackage: Int = 0,
    val delayInPackage: Int = 0,
    override val isRoutable: Boolean = true,
    override val isFreePad: Boolean = false,
    /** Whether this is one of several that make up a shape of the board. */
    val isPart: Boolean = false,
    /** Whether this is on the edge of the board, where castellated holes may be. */
    val isEdge: Boolean = false,
    holeShape: Shape? = null,
    private val holeLayers: LayerRange = layers,
    private val isUnplated: Boolean = false,
) : RoutedItem() {
    override val kind: Int get() = Kinds.SOLID
    override val hole: Hole? = holeShape?.let { Hole(it, holeLayers, this, isUnplated) }
    override val anchorCount: Int get() = maxOf(1, anchors.size)
    override fun anchor(index: Int): Point = if (anchors.isEmpty()) at else anchors[index]
    override fun shape(layer: Int): Shape? = shape

    fun movedTo(place: Point): Solid {
        val by = place - at
        return Solid(
            place, shape?.moved(by), layers, net, parent, anchors, offset, rotation, lengthInPackage, delayInPackage, isRoutable,
            isFreePad, isPart, isEdge, hole?.shape(0)?.moved(by), holeLayers, isUnplated,
        ).also {
            it.marks = marks
            it.rank = rank
        }
    }
}

/** The hole of [owner], or one of its own. */
class Hole(
    private val shape: Shape,
    override val layers: LayerRange,
    val owner: RoutedItem? = null,
    /** Whether this is the slot of a pad without copper in it. */
    val isUnplatedSlot: Boolean = false,
) : RoutedItem() {
    override val kind: Int get() = Kinds.HOLE
    override val net: Int get() = owner?.net ?: NoNet.NEVER
    override val parent: PlacedItem? get() = owner?.parent
    override val isFreePad: Boolean get() = owner?.isFreePad == true
    override val isVirtual: Boolean get() = false
    override val isRoutable: Boolean get() = owner?.isRoutable != false
    override val owningWorld: World? get() = owner?.home ?: home
    override fun shape(layer: Int): Shape = shape

    override fun buildHull(clearance: Int, layer: Int, hasRing: Boolean): Polyline = when (shape) {
        is Disc -> octagonAround(shape.center, shape.radius * 2, clearance)
        else -> hullOf(shape, clearance)
    }
}
