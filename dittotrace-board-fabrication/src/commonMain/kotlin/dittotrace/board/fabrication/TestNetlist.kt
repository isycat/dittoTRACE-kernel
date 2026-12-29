package dittotrace.board.fabrication

import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.drill
import dittotrace.board.view.PadItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.Point
import dittotrace.geometry.normalized
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.math.abs

/** How the file for the electrical test is made. */
data class TestNetlistOptions(
    val start: StartPoint = StartPoint.BOARD_ORIGIN,
    /** Whether pads that are on no net are listed too. */
    val hasUnconnected: Boolean = true,
)

/** The file by which a maker tests the bare board: every place that a probe can touch, and its net. It is in the format IPC-D-356A. */
fun testNetlistFile(facts: BoardFacts, options: TestNetlistOptions = TestNetlistOptions()): ExportedFile {
    val points = TestPoints(facts, options).all()
    val names = SignalNames(points.map { it.net })
    val name = facts.view.texts.project.name
    val lines = buildList {
        add("P  JOB   " + name.plain(keepsSpaces = true))
        addAll(HEADER)
        addAll(names.aliases)
        for (point in points.sortedBy { names.of(it.net) }) addAll(point.lines(names.of(point.net)))
        add("999")
    }
    return ExportedFile("$name.d356", lines.joinToString("") { it.padEnd(LINE_WIDTH) + "\n" })
}

/** Lengths are in ten thousandths of an inch. */
private val HEADER = listOf("P  CODE  00", "P  UNITS CUST 0", "P  arrayDim   N", "P  VER   IPC-D-356A", "P  IMAGE PRIMARY")
private const val LINE_WIDTH = 80

/** This with a question mark for each letter that the format does not know. */
private fun String.plain(keepsSpaces: Boolean = false) =
    map { if (it in '!'..'~' || (keepsSpaces && it == ' ')) it else '?' }.joinToString("")

/** What the format calls the nets, which has room for few letters and makes no difference between small and capital ones. */
private class SignalNames(nets: List<String>) {
    private val given = HashMap<String, String>()

    /** The lines that say which net a made up name stands for. */
    val aliases: List<String>

    init {
        val capitals = nets.filter { it.isNotEmpty() }.distinct().sorted().associateWith { net -> net.plain().asCapitals() }
        val users = capitals.values.groupingBy { it }.eachCount()
        val made = generateSequence(0) { it + 1 }.map { "M" + it.toString(ALIAS_BASE).uppercase().padStart(ALIAS_DIGITS, '0') }
            .filter { it !in users }.iterator()
        aliases = buildList {
            for ((net, name) in capitals) {
                val isClear = name.length <= WIDTH && name != NONE && users[name] == 1
                val own = if (isClear) name else made.next()
                given[net] = own
                // The end of a long name tells more, as the beginning is the same for all nets of a sheet.
                if (!isClear) add("P  NNAME$own " + net.plain().takeLast(SOURCE_WIDTH))
            }
        }
    }

    fun of(net: String): String = given[net] ?: NONE

    private fun String.asCapitals() = map { if (it in 'a'..'z') it.uppercaseChar() else it }.joinToString("")

    private companion object {
        const val NONE = "N/C"
        const val WIDTH = 14
        const val SOURCE_WIDTH = 58
        const val ALIAS_BASE = 36
        const val ALIAS_DIGITS = 4
    }
}

/** Finds the places that a probe can touch. */
private class TestPoints(private val facts: BoardFacts, private val options: TestNetlistOptions) {
    private val board = facts.board
    private val origin = options.start.on(board)
    private val lastLayer = board.layers.copperCount

    fun all(): List<TestPoint> {
        val vias = ArrayList<TestPoint>()
        val pads = ArrayList<TestPoint>()
        facts.view.forEach { item ->
            when (item) {
                is ViaItem -> vias += of(item)
                is PadItem -> of(item)?.let { pads += it }
                else -> Unit
            }
        }
        return vias + pads
    }

    private fun of(item: ViaItem): TestPoint {
        val via = item.item
        val isThrough = via.first == Layer.FRONT_COPPER && via.last == Layer.BACK_COPPER
        val ends = listOf(via.first, via.last)
        val seen = ends.filter { it == Layer.FRONT_COPPER || it == Layer.BACK_COPPER }.ifEmpty { ends }
        val usual = board.setup.vias
        return TestPoint(
            TestOwner(board.nets.name(via.net), "VIA", pin = ""),
            if (isThrough) TestPoint.Kind.HOLE else TestPoint.Kind.BLIND,
            TestAccess(
                side = side(LayerSet.of(ends)) ?: 0,
                place = from(via.at),
                isFrontCovered = via.isClosed(Layer.FRONT_COPPER, usual),
                isBackCovered = via.isClosed(Layer.BACK_COPPER, usual),
            ),
            size = Point(seen.minOf(via::width), 0),
            drill = facts.drill(item),
            span = if (isThrough) null else TestSpan(number(via.first), number(via.last), lastLayer),
        )
    }

    /** Null for a pad without copper, and for one that is not wanted. */
    private fun of(item: PadItem): TestPoint? {
        val pad = item.item
        val side = side(pad.layers)
        val footprint = checkNotNull(item.parent) { "A pad is always part of a footprint" }.item
        if (side == null || (pad.net == Nets.NONE && !options.hasUnconnected)) return null
        val layer = if (footprint.isOnBack) Layer.BACK_COPPER else Layer.FRONT_COPPER
        val size = item.placed.size(layer)
        val kind = when (pad.kind) {
            Pad.Kind.PLATED_HOLE -> TestPoint.Kind.HOLE
            Pad.Kind.HOLE -> TestPoint.Kind.BARE_HOLE
            else -> TestPoint.Kind.SURFACE
        }
        // The copper of a surface pad may lie beside its place, where a probe could meet nothing or the hole of another pad.
        val place = if (kind == TestPoint.Kind.SURFACE) item.placed.center(layer) else item.placed.at
        return TestPoint(
            TestOwner(board.nets.name(pad.net), footprint.reference, pad.number),
            kind,
            TestAccess(side, from(place), Layer.FRONT_MASK !in pad.layers, Layer.BACK_MASK !in pad.layers),
            size = if (pad.stack.shape(layer).kind == PadShape.Kind.CIRCLE) Point(size.x, 0) else size,
            drill = item.placed.pad.stack.drill?.size?.let { minOf(it.x, it.y) } ?: 0,
            degrees = (-item.placed.angle).normalized().degrees.rounded() % FULL_TURN,
        )
    }

    private fun from(p: Point) = Point(p.x - origin.x, origin.y - p.y)

    /** The layer that a probe comes to first, 0 where it may come from both sides, or null where there is no copper. */
    private fun side(layers: LayerSet): Int? {
        val isBack = Layer.BACK_COPPER in layers
        return when {
            Layer.FRONT_COPPER in layers -> if (isBack) 0 else 1
            isBack -> lastLayer
            else -> LayerSet.ALL_COPPER.firstOrNull { it in layers }?.let(::number)
        }
    }

    private fun number(layer: Layer) = if (layer == Layer.BACK_COPPER) lastLayer else layer.copperOrdinal + 1

    private companion object {
        const val FULL_TURN = 360
    }
}

/** The layers that a hole joins, on a board that has [count]. */
private class TestSpan(first: Int, last: Int, count: Int) {
    val reachesSurface: Boolean = first == 1 || last == count
    val text: String = listOf(first, last).joinToString("") { "L" + it.toString().padStart(2, '0') }
}

/** What is touched: a [pin] of a [part], or a via. */
private class TestOwner(val net: String, private val part: String, private val pin: String) {
    val hasPin: Boolean get() = pin.isNotEmpty()

    fun text(signal: String): String {
        fun field(name: String, width: Int) = name.plain(keepsSpaces = true).take(width).padEnd(width)
        return signal.padEnd(SIGNAL_WIDTH) + field(part, PART_WIDTH) + (if (hasPin) "-" else " ") + field(pin, PIN_WIDTH)
    }

    private companion object {
        /** With the three spaces behind it. */
        const val SIGNAL_WIDTH = 17
        const val PART_WIDTH = 6
        const val PIN_WIDTH = 4
    }
}

/** From where it is touched: the layer that a probe comes to first, 0 for both sides, and which sides the solder mask is over. */
private class TestAccess(side: Int, place: Point, isFrontCovered: Boolean, isBackCovered: Boolean) {
    val text: String = "A" + side.toString().padStart(2, '0') + "X" + signed(place.x) + "Y" + signed(place.y)
    val covered: String = " S" + ((if (isFrontCovered) 1 else 0) + if (isBackCovered) 2 else 0)

    private fun signed(length: Int): String {
        val value = inTenths(length, PLACE_DIGITS)
        return (if (value < 0) "-" else "+") + abs(value).toString().padStart(PLACE_DIGITS, '0')
    }

    private companion object {
        const val PLACE_DIGITS = 6
    }
}

/** A place where a probe can touch a net. */
private class TestPoint(
    private val owner: TestOwner,
    private val kind: Kind,
    private val access: TestAccess,
    /** The size of the copper, whose height is 0 where it is round. */
    private val size: Point,
    private val drill: Int,
    private val degrees: Int = 0,
    private val span: TestSpan? = null,
) {
    enum class Kind(val code: String) { HOLE("317"), BLIND("307"), SURFACE("327"), BARE_HOLE("367") }

    val net: String get() = owner.net

    fun lines(signal: String): List<String> {
        val name = owner.text(signal)
        // What has no pin is somewhere in the middle of its net, and not at an end of it.
        val start = kind.code + name + if (owner.hasPin) " " else "M"
        val hole = if (drill == 0) "" else "D" + digits(drill) + if (kind == Kind.BARE_HOLE) "U" else "P"
        val copper = "X" + digits(size.x) + "Y" + digits(size.y) + "R" + degrees.toString().padStart(3, '0')
        val line = start + hole.padEnd(HOLE_WIDTH) + access.text
        if (span == null) return listOf(line + copper + access.covered)
        val own = line + " ".repeat(copper.length) + access.covered + span.text
        // The copper of a hole that does not go through has a line of its own, if it can be touched at all.
        val more = "027" + name + " ".repeat(1 + HOLE_WIDTH) + access.text + copper + access.covered
        return if (span.reachesSurface) listOf(own, more) else listOf(own)
    }

    private fun digits(length: Int) = inTenths(length, SIZE_DIGITS).toString().padStart(SIZE_DIGITS, '0')

    private companion object {
        const val SIZE_DIGITS = 4
        const val HOLE_WIDTH = 6
    }
}

/** The [length] in ten thousandths of an inch, or the most that [digits] can say. */
private fun inTenths(length: Int, digits: Int): Int {
    val most = "9".repeat(digits).toInt()
    return (length / NANOMETRES).rounded().coerceIn(-most, most)
}

private const val NANOMETRES = 2540.0
