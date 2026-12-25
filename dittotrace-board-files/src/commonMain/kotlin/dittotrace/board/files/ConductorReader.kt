package dittotrace.board.files

import dittotrace.board.Drill
import dittotrace.board.HoleMouth
import dittotrace.board.Nets
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.SideFinish
import dittotrace.board.TeardropStyle
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.UnusedRings
import dittotrace.board.Via
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.anyText
import dittotrace.files.flagOr
import dittotrace.files.lists
import dittotrace.files.onlyDouble
import dittotrace.files.onlyInt
import dittotrace.files.onlyLength
import dittotrace.files.onlyPoint
import dittotrace.files.optionalFlag
import dittotrace.files.parts
import dittotrace.files.unexpected
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.isStraightArc
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.syntax.Token

/** Reads a track; null for one that is not on copper. */
internal fun KicadReader.track(frame: ReadFrame): Track? {
    val head = ItemHead(this)
    var start = Point.ZERO
    var mid: Point? = null
    var end = Point.ZERO
    var width = 0
    var layer = Layer.FRONT_COPPER
    var hasMaskOpening = false
    var maskMargin: Int? = null
    var net = Nets.NONE
    parts {
        when (it) {
            Word.START -> start = onlyPoint()
            Word.MID -> mid = onlyPoint()
            Word.END -> end = onlyPoint()
            Word.WIDTH -> width = onlyLength()
            Word.LAYER -> layer = onlyLayer(frame)
            Word.LAYERS -> {
                val layers = onlyLayers(frame)
                val masks = layers.nonCopper
                layer = layers.copper.single() ?: fail("a track is on one copper layer")
                val mask = if (layer == Layer.BACK_COPPER) Layer.BACK_MASK else Layer.FRONT_MASK
                if (masks.isNotEmpty() && (!layer.isOuterCopper || masks != LayerSet.of(mask))) fail("this mask is not over the track")
                hasMaskOpening = masks.isNotEmpty()
            }
            Word.SOLDER_MASK_MARGIN -> maskMargin = onlyLength()
            Word.NET -> net = onlyNet(frame)
            Word.STATUS -> skip()
            else -> if (!head.read(it)) unexpected()
        }
    }
    if (!layer.isCopper) return null
    val middle = mid
    if (middle == null || isStraightArc(start, middle, end)) {
        return TrackSegment(head.id, start, end, width, layer, net, hasMaskOpening, maskMargin, head.isLocked, head.properties)
    }
    return TrackArc(head.id, start, middle, end, width, layer, net, hasMaskOpening, maskMargin, head.isLocked, head.properties)
}

/** What a file says of the hole of a pad or a via beside its size. */
internal class HoleParts(private val reader: KicadReader, private val frame: ReadFrame) {
    private var second: Drill? = null
    private var third: Drill? = null
    private var frontMouth: HoleMouth? = null
    private var backMouth: HoleMouth? = null
    private var mask: Pair<Boolean?, Boolean?> = null to null
    private var cover: Pair<Boolean?, Boolean?>
    private var plug: Pair<Boolean?, Boolean?>
    private var isFilled: Boolean?
    private var isCapped: Boolean?
    private var removesRings = false
    private var keepsEnds = false
    private var onlyEnds = false

    /** The layers where a zone needs the ring; null where the file does not say. */
    var zoneLayers: LayerSet? = null
        private set

    init {
        // Files that could not say how vias are closed meant that they are not.
        val usual = if (reader.version < Versions.VIA_PROTECTION) false else null
        cover = usual to usual
        plug = usual to usual
        isFilled = usual
        isCapped = usual
    }

    /** Reads the list that begins with [word] if it is about these; false for any other. */
    fun read(word: Word): Boolean {
        when (word) {
            Word.BACKDRILL -> second = drill()
            Word.TERTIARY_DRILL -> third = drill()
            Word.FRONT_POST_MACHINING -> frontMouth = mouth()
            Word.BACK_POST_MACHINING -> backMouth = mouth()
            Word.TENTING -> mask = reader.sides()
            Word.REMOVE_UNUSED_LAYERS -> removesRings = reader.flagOr(true)
            Word.KEEP_END_LAYERS -> keepsEnds = reader.flagOr(true)
            Word.ZONE_LAYER_CONNECTIONS -> {
                var needed = LayerSet.NONE
                while (reader.next() != Token.CLOSE) {
                    val layer = frame.layer(reader.currentText())
                    if (!layer.isCopper) reader.fail("a copper layer is needed here")
                    needed += layer
                }
                zoneLayers = needed
            }
            else -> return false
        }
        return true
    }

    /** As [read], for what only vias have. */
    fun readOfVia(word: Word): Boolean {
        when (word) {
            Word.START_END_ONLY -> onlyEnds = reader.flagOr(true)
            Word.COVERING -> cover = reader.sides()
            Word.PLUGGING -> plug = reader.sides()
            Word.FILLING -> isFilled = reader.optionalFlag().also { reader.close() }
            Word.CAPPING -> isCapped = reader.optionalFlag().also { reader.close() }
            else -> return read(word)
        }
        return true
    }

    /** The [stack] with all these. */
    fun of(stack: PadStack, isVia: Boolean): PadStack = stack.copy(
        secondDrill = second,
        thirdDrill = third,
        front = SideFinish(frontMouth, mask.first, if (isVia) cover.first else null, if (isVia) plug.first else null),
        back = SideFinish(backMouth, mask.second, if (isVia) cover.second else null, if (isVia) plug.second else null),
        isFilled = if (isVia) isFilled else null,
        isCapped = if (isVia) isCapped else null,
        unusedRings = when {
            onlyEnds -> UnusedRings.ONLY_ENDS
            !removesRings -> UnusedRings.KEEP
            keepsEnds -> UnusedRings.KEEP_ENDS
            else -> UnusedRings.REMOVE
        },
    )

    /** Reads a hole that is drilled again; null where it has no size or no layers. */
    private fun drill(): Drill? {
        var size = 0
        var first: Layer? = null
        var last: Layer? = null
        reader.lists {
            when (it) {
                Word.SIZE -> size = reader.onlyLength()
                Word.LAYERS -> {
                    first = endLayer()
                    last = endLayer()
                    reader.close()
                }
                else -> reader.unexpected()
            }
        }
        val from = first ?: return null
        val to = last ?: return null
        return if (size > 0) Drill(Point(size, size), false, from, to) else null
    }

    private fun endLayer(): Layer? {
        val name = reader.anyText()
        return if (name == "UNDEFINED") null else frame.layer(name)
    }

    private fun mouth(): HoleMouth? {
        var isCone: Boolean? = null
        var mouth = HoleMouth(false)
        reader.parts {
            when (it) {
                Word.COUNTERSINK -> isCone = true
                Word.COUNTERBORE -> isCone = false
                Word.SIZE -> mouth = mouth.copy(size = reader.onlyLength())
                Word.DEPTH -> mouth = mouth.copy(depth = reader.onlyLength())
                Word.ANGLE -> mouth = mouth.copy(tenthDegrees = (reader.onlyDouble() * 10.0).rounded())
                else -> reader.unexpected()
            }
        }
        return isCone?.let { mouth.copy(isCone = it) }
    }
}

internal fun KicadReader.via(frame: ReadFrame): Via {
    val head = ItemHead(this)
    val hole = HoleParts(this, frame)
    var at = Point.ZERO
    var kind = Via.Kind.THROUGH
    var size = 0
    var drill = 0
    var first = Layer.FRONT_COPPER
    var last = Layer.BACK_COPPER
    var net = Nets.NONE
    var isFree = false
    var teardrops = TeardropStyle.DEFAULT
    var mode = PadStack.Mode.SAME
    val sizes = mutableMapOf<Layer, Int>()
    parts {
        when (it) {
            Word.BLIND -> kind = Via.Kind.BLIND
            Word.BURIED -> kind = Via.Kind.BURIED
            Word.MICRO -> kind = Via.Kind.MICRO
            Word.AT -> at = onlyPoint()
            Word.SIZE -> size = onlyLength()
            Word.DRILL -> drill = onlyLength()
            Word.LAYERS -> {
                first = layer(frame)
                last = layer(frame)
                close()
            }
            Word.NET -> net = onlyNet(frame)
            Word.FREE -> isFree = flagOr(true)
            Word.PADSTACK -> mode = stackLayers(frame) { layer ->
                lists { part ->
                    if (part != Word.SIZE) unexpected()
                    sizes[layer] = onlyLength()
                }
            }
            Word.TEARDROPS -> teardrops = teardropStyle()
            Word.STATUS -> skip()
            else -> if (!head.read(it) && !hole.readOfVia(it)) unexpected()
        }
    }
    if (kind == Via.Kind.THROUGH) {
        first = Layer.FRONT_COPPER
        last = Layer.BACK_COPPER
    } else if (first != last && !last.isBelow(first)) {
        first = last.also { last = first }
    }
    sizes[Layer.FRONT_COPPER] = size
    val shapes = sizes.mapValues { PadShape(size = Point(it.value, it.value)) }
    val holed = PadStack(shapes, mode, if (drill > 0) Drill(Point(drill, drill), false, first, last) else null)
    val stack = hole.of(holed, isVia = true)
    return Via(head.id, at, stack, kind, first, last, net, isFree, hole.zoneLayers, teardrops, head.isLocked, head.properties)
}

/** Reads the shapes of a pad or a via on single layers, each with [read], and gives which layers have their own. */
internal inline fun KicadReader.stackLayers(frame: ReadFrame, read: (Layer) -> Unit): PadStack.Mode {
    var mode = PadStack.Mode.SAME
    lists {
        when (it) {
            Word.MODE -> {
                next()
                mode = when (word) {
                    Word.FRONT_INNER_BACK -> PadStack.Mode.FRONT_INNER_BACK
                    Word.CUSTOM -> PadStack.Mode.PER_LAYER
                    else -> unexpected()
                }
                close()
            }
            Word.LAYER -> {
                val name = anyText()
                val isInner = name == "Inner" && mode == PadStack.Mode.FRONT_INNER_BACK
                val layer = if (isInner) PadStack.INNER else frame.layer(name)
                if (!layer.isCopper) fail("$name is not a layer of a pad")
                read(layer)
            }
            else -> unexpected()
        }
    }
    return mode
}

internal fun KicadReader.teardropStyle(): TeardropStyle {
    var style = TeardropStyle.DEFAULT.copy(isOn = false, spansTwoTracks = false, isOnPadsInZones = true)
    parts {
        style = when (it) {
            Word.ENABLED -> style.copy(isOn = flagOr(true))
            Word.ALLOW_TWO_SEGMENTS -> style.copy(spansTwoTracks = flagOr(true))
            Word.PREFER_ZONE_CONNECTIONS -> style.copy(isOnPadsInZones = !flagOr(false))
            Word.BEST_LENGTH_RATIO -> style.copy(lengthRatio = onlyDouble())
            Word.MAX_LENGTH -> style.copy(longest = onlyLength())
            Word.BEST_WIDTH_RATIO -> style.copy(widthRatio = onlyDouble())
            Word.MAX_WIDTH -> style.copy(widest = onlyLength())
            Word.CURVE_POINTS -> style.copy(isCurved = onlyInt() > 0)
            Word.CURVED_EDGES -> style.copy(isCurved = flagOr(true))
            Word.FILTER_RATIO -> style.copy(filterRatio = onlyDouble())
            else -> unexpected()
        }
    }
    return style
}

/** The spokes of a round pad, where a file from before those of custom pads were like them says nothing. */
internal val STRAIGHT_SPOKES = Angle.QUARTER
