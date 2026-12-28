package dittotrace.board.files

import dittotrace.board.Nets
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.anyId
import dittotrace.files.anyText
import dittotrace.files.currentName
import dittotrace.files.flagOr
import dittotrace.files.lists
import dittotrace.files.newId
import dittotrace.files.onlyPoint
import dittotrace.files.open
import dittotrace.files.optionalFlag
import dittotrace.files.parts
import dittotrace.files.unexpected
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Transform
import dittotrace.geometry.add
import dittotrace.geometry.normalized
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.withBracedOverbars
import dittotrace.syntax.Token

/** What is known while a file is read: its nets, what it calls its layers, and the footprint being read. */
internal class ReadFrame(private val nets: Nets.Editor?) {
    /** The nets by the numbers that older files gave them. */
    val netNumbers = HashMap<Int, Int>()

    /** How the footprint being read is put on the board; null outside of one. */
    var footprint: Transform? = null

    private val layers = HashMap<String, Layer>()
    private val layerSets = HashMap(LAYER_SETS)

    /** The names of layers the board does not have. */
    val unknownLayers = LinkedHashSet<String>()

    fun nameLayer(name: String, layer: Layer) {
        layers[name] = layer
        layerSets[name] = LayerSet.of(layer)
    }

    /** The layer called [name]. What is on one that is not known goes to that of the comments. */
    fun layer(name: String): Layer {
        val layer = layers[name] ?: Layer.ofFileName(name)
        if (layer != Layer.UNDEFINED && layer != Layer.RESCUE) return layer
        unknownLayers += name
        return Layer.COMMENTS
    }

    fun layers(name: String): LayerSet = layerSets[name] ?: LayerSet.of(layer(name))

    fun net(name: String): Int = nets?.named(name) ?: Nets.NONE

    fun netName(net: Int): String = nets?.get(net)?.name.orEmpty()

    /** What is at [p] on the board, in the frame of the footprint. */
    fun toFrame(p: Point): Point = footprint?.undo(p) ?: p

    fun toFrame(angle: Angle): Angle = footprint?.let { (angle - it.rotation).normalized() } ?: angle

    private companion object {
        val LAYER_SETS: Map<String, LayerSet> = buildMap {
            put("*.Cu", LayerSet.ALL_COPPER)
            put("*In.Cu", LayerSet.INNER_COPPER)
            put("F&B.Cu", LayerSet.OUTER_COPPER)
            putAll(PAIRS)
            // Names from when the inner layers were counted from the back.
            for (i in 1..OLD_INNER) put("Inner$i.Cu", LayerSet.of(Layer.inner(OLD_INNER + 1 - i)))
        }

        const val OLD_INNER = 14
    }
}

/** What all items say of themselves. */
internal class ItemHead(private val reader: KicadReader) {
    private var given: Uuid? = null
    var isLocked = false
    var properties: Map<String, String> = emptyMap()
        private set

    val hasId: Boolean get() = given != null
    val id: Uuid get() = given ?: reader.newId().also { given = it }

    /** Reads the list that begins with [word] if it is about these; false for any other. */
    fun read(word: Word): Boolean {
        when (word) {
            Word.UUID, Word.TSTAMP -> {
                given = reader.anyId()
                reader.close()
            }
            Word.LOCKED -> isLocked = reader.flagOr(true)
            Word.CUSTOM_PROPERTY -> {
                val own = LinkedHashMap(properties)
                own[reader.anyText()] = reader.anyText()
                reader.close()
                properties = own
            }
            else -> return false
        }
        return true
    }
}

/** Reads the name of a layer. */
internal fun KicadReader.layer(frame: ReadFrame): Layer = frame.layer(anyText())

internal fun KicadReader.onlyLayer(frame: ReadFrame): Layer = layer(frame).also { close() }

/** Reads the names of layers and sets of them to the end of the list. */
internal fun KicadReader.onlyLayers(frame: ReadFrame): LayerSet {
    var layers = LayerSet.NONE
    while (next() != Token.CLOSE) layers = layers or frame.layers(currentText())
    return layers
}

/** The name of a net in [text], which older files write in another way. */
internal fun KicadReader.netName(text: String): String = if (version < Versions.BRACED_OVERBARS) withBracedOverbars(text) else text

/** Reads the net of an item, by its name or by its number. */
internal fun KicadReader.onlyNet(frame: ReadFrame): Int {
    val net = if (next() == Token.NUMBER) {
        frame.netNumbers[currentInt()] ?: Nets.NONE
    } else {
        frame.net(netName(currentName()))
    }
    close()
    return net
}

/** Reads a corner or an arc into [line], where the reader is at the bracket of one. */
private fun KicadReader.outlinePart(line: Polyline) {
    if (token != Token.OPEN) fail("a corner is needed here")
    next()
    when (word) {
        Word.XY -> line.add(onlyPoint())
        Word.ARC -> {
            var start: Point? = null
            var mid: Point? = null
            var end: Point? = null
            lists {
                when (it) {
                    Word.START -> start = onlyPoint()
                    Word.MID -> mid = onlyPoint()
                    Word.END -> end = onlyPoint()
                    else -> unexpected()
                }
            }
            line.add(Arc(start ?: fail("an arc has a start"), mid ?: fail("an arc has a middle"), end ?: fail("an arc has an end")))
        }
        else -> unexpected()
    }
}

/** Reads the corners and arcs of a closed line to the end of the list. */
internal fun KicadReader.outline(): Polyline = Polyline(closed = true).also { while (next() != Token.CLOSE) outlinePart(it) }

/** Reads a point in a list of its own. */
internal fun KicadReader.xy(): Point {
    open(Word.XY)
    return onlyPoint()
}

/** Reads what holds of the front and the back. Older files only name the sides where it does. */
internal fun KicadReader.sides(): Pair<Boolean?, Boolean?> {
    var front: Boolean? = null
    var back: Boolean? = null
    parts { word ->
        val value = if (isList) optionalFlag().also { close() } else true
        when (word) {
            Word.FRONT -> front = value
            Word.BACK -> back = value
            Word.NONE -> {
                front = null
                back = null
            }
            else -> unexpected()
        }
    }
    return front to back
}
