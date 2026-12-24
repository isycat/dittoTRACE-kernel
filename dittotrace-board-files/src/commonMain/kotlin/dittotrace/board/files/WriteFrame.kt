package dittotrace.board.files

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Footprint
import dittotrace.board.Nets
import dittotrace.files.flag
import dittotrace.files.id
import dittotrace.files.properties
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.syntax.SyntaxWriter

/** What the items being written are in: a board, a footprint, or a footprint on a board. */
internal class WriteFrame(val board: Board?, val footprint: Footprint? = null) {
    /** What names of shapes and texts begin with. */
    val prefix: String = if (footprint == null) "gr" else "fp"

    val copper: LayerSet = LayerSet.copper(board?.layers?.copperCount ?: Layer.MAX_COPPER)

    val copperStack: List<Layer> = copper.copperStack()

    /** Whether the file has a place for [net]; files of single footprints name no nets. */
    fun isOnNet(net: Int): Boolean = board != null && net != Nets.NONE

    fun netName(net: Int): String = board?.nets?.name(net).orEmpty()

    /** Where a point of what is written is on the board. */
    fun onBoard(p: Point): Point = footprint?.transform?.apply(p) ?: p

    /** An angle as it is on the board. */
    fun onBoard(angle: Angle): Angle = footprint?.let { angle + it.transform.rotation } ?: angle
}

internal fun SyntaxWriter.length(value: Int): Unit = units(value, PLACES)

internal fun SyntaxWriter.lengths(name: String, vararg values: Int): Unit = list(name) { values.forEach { length(it) } }

internal fun SyntaxWriter.point(p: Point) {
    length(p.x)
    length(p.y)
}

internal fun SyntaxWriter.place(name: String, p: Point): Unit = list(name) { point(p) }

internal fun SyntaxWriter.angle(name: String, angle: Angle): Unit = list(name) { tenDigits(angle.degrees) }

internal fun SyntaxWriter.number(name: String, value: Double): Unit = list(name) { number(value) }

internal fun SyntaxWriter.int(name: String, value: Int): Unit = list(name) { int(value) }

internal fun SyntaxWriter.word(name: String, value: String): Unit = list(name) { word(value) }

internal fun SyntaxWriter.lockedFlag(item: BoardItem) {
    if (item.isLocked) flag("locked", true)
}

/** Writes what most items end with. */
internal fun SyntaxWriter.ending(item: BoardItem) {
    id(item.id)
    properties(item.properties)
}

internal fun SyntaxWriter.layer(layer: Layer, isKnockout: Boolean = false): Unit = list("layer") {
    string(layer.fileName)
    if (isKnockout) word("knockout")
}

internal val PAIRS = listOf(
    "*.Adhes" to LayerSet.of(Layer.BACK_ADHESIVE) + Layer.FRONT_ADHESIVE,
    "*.Paste" to LayerSet.of(Layer.BACK_PASTE) + Layer.FRONT_PASTE,
    "*.SilkS" to LayerSet.of(Layer.BACK_SILK) + Layer.FRONT_SILK,
    "*.Mask" to LayerSet.of(Layer.BACK_MASK) + Layer.FRONT_MASK,
    "*.CrtYd" to LayerSet.of(Layer.BACK_COURTYARD) + Layer.FRONT_COURTYARD,
    "*.Fab" to LayerSet.of(Layer.BACK_FABRICATION) + Layer.FRONT_FABRICATION,
)

/** Writes [layers], those that come in pairs or sets under one name unless each [isNamed]. */
internal fun SyntaxWriter.layers(layers: LayerSet, frame: WriteFrame, isNamed: Boolean = false): Unit = list("layers") {
    var left = layers
    if (!isNamed) {
        if (layers.containsAll(frame.copper)) {
            string("*.Cu")
            left -= LayerSet.ALL_COPPER
        } else if (layers and frame.copper == LayerSet.OUTER_COPPER) {
            string("*.Cu")
            left -= LayerSet.OUTER_COPPER
        }
        for ((name, pair) in PAIRS) {
            if (!left.containsAll(pair)) continue
            string(name)
            left -= pair
        }
    }
    left.forEach { string(it.fileName) }
}

/** Writes the corners and arcs of [line]. */
internal fun SyntaxWriter.outline(line: Polyline): Unit = list("pts") {
    var i = 0
    while (i < line.size) {
        val arc = line.arcIndex(i)
        if (arc < 0) {
            place("xy", line[i])
        } else {
            val piece = line.arcs[arc]
            list("arc") {
                place("start", piece.start)
                place("mid", piece.mid)
                place("end", piece.end)
            }
            while (i + 1 < line.size && line.arcIndex(i + 1) == arc) i++
        }
        i++
    }
}
