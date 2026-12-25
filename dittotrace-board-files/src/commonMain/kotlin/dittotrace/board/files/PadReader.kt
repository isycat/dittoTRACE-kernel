package dittotrace.board.files

import dittotrace.board.Drill
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.PadPrimitive
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TeardropStyle
import dittotrace.board.ZoneJoin
import dittotrace.drawing.Fill
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.anyText
import dittotrace.files.currentName
import dittotrace.files.lists
import dittotrace.files.oneOf
import dittotrace.files.onlyAngle
import dittotrace.files.onlyDouble
import dittotrace.files.onlyInt
import dittotrace.files.onlyLength
import dittotrace.files.onlyPoint
import dittotrace.files.parts
import dittotrace.files.point
import dittotrace.files.unexpected
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.syntax.Token

private fun <T> words(names: Map<T, String>): Map<Word, T> = names.entries.associate { Word.valueOf(it.value.uppercase()) to it.key }

private val KINDS = words(PAD_KINDS)

private val SHAPES = words(PAD_SHAPES - PadShape.Kind.CHAMFERED_RECTANGLE)

private val ROLES = words(PAD_ROLES)

private val CORNERS = PadShape.Corner.entries.associateBy { Word.valueOf(it.name) }

internal fun KicadReader.pad(frame: ReadFrame): Pad = PadReader(this, frame).read()

/** Reads a measure for which older files write 0 where they have none. */
internal fun <T : Number> KicadReader.unlessZeroOnce(value: T): T? =
    value.takeIf { version > Versions.LAST_ZERO_IS_UNSAID || value.toDouble() != 0.0 }

internal fun KicadReader.zoneJoin(): ZoneJoin? = ZoneJoin.entries.getOrNull(onlyInt())

private class PadReader(private val reader: KicadReader, private val frame: ReadFrame) {
    private val head = ItemHead(reader)
    private val hole = HoleParts(reader, frame)
    private val number = reader.anyText()
    private val kind = reader.oneOf(KINDS)
    private var main = PadShape(reader.oneOf(SHAPES))
    private val others = mutableMapOf<Layer, PadShape>()
    private var mode = PadStack.Mode.SAME
    private var drillSize = if (kind == Pad.Kind.PLATED_HOLE) Point(1, 1) else Point.ZERO
    private var isSlot = false
    private var at = Point.ZERO
    private var angle = Angle.ZERO
    private var layers = LayerSet.NONE
    private var net = Nets.NONE
    private var role: Pad.Role? = null
    private var terminal: Pad.Terminal? = null
    private var pinName = ""
    private var pinType = ""
    private var lengthInPart = 0
    private var delayInPart = 0
    private var maskMargin: Int? = null
    private var pasteMargin: Int? = null
    private var pasteMarginRatio: Double? = null
    private var clearance: Int? = null
    private var isHullInZones = false
    private var teardrops = TeardropStyle.DEFAULT

    fun read(): Pad {
        reader.parts {
            val known = placePart(it) || partPart(it) || ruleElement(it) || head.read(it) || hole.read(it)
            if (!known) {
                main = if (it == Word.ZONE_CONNECT) {
                    main.copy(zoneJoin = reader.zoneJoin())
                } else {
                    shapePart(it, main) ?: reader.unexpected()
                }
            }
        }
        val shapes = others.mapValues { sized(it.value) } + (Layer.FRONT_COPPER to sized(withOldSpokes(main)))
        val drill = if (drillSize.x > 0 || drillSize.y > 0) Drill(drillSize, isSlot) else null
        val pad = Pad(
            head.id,
            number,
            kind,
            at,
            hole.of(PadStack(shapes, mode, drill), isVia = false),
            layers,
            frame.toFrame(angle),
            net,
            role,
            terminal,
            pinName,
            pinType,
            lengthInPart,
            delayInPart,
            maskMargin,
            pasteMargin,
            pasteMarginRatio,
            clearance,
            isHullInZones,
            hole.zoneLayers,
            teardrops,
            false,
            head.properties,
        )
        return if (kind == Pad.Kind.HOLE || pad.isAperture) pad.copy(number = "") else pad
    }

    private fun placePart(word: Word): Boolean {
        when (word) {
            Word.AT -> {
                at = reader.point()
                if (reader.next() == Token.NUMBER) {
                    angle = Angle(reader.currentDouble())
                    reader.next()
                }
                if (reader.token != Token.CLOSE) reader.unexpected()
            }
            Word.DRILL -> readDrill()
            Word.LAYERS -> layers = reader.onlyLayers(frame)
            Word.NET -> readNet()
            Word.PADSTACK -> mode = reader.stackLayers(frame) { others[it] = layerShape(others[it] ?: main) }
            Word.TEARDROPS -> teardrops = reader.teardropStyle()
            else -> return false
        }
        return true
    }

    /** Reads what the pad is to the part it is for. */
    private fun partPart(word: Word): Boolean {
        when (word) {
            Word.PINFUNCTION -> pinName = reader.anyText().also { reader.close() }
            Word.PINTYPE -> pinType = reader.anyText().also { reader.close() }
            Word.SIM_ELECTRICAL_TYPE -> {
                reader.next()
                terminal = when (reader.word) {
                    Word.SOURCE -> Pad.Terminal.SOURCE
                    Word.SINK -> Pad.Terminal.SINK
                    else -> null
                }
                reader.close()
            }
            Word.DIE_LENGTH -> lengthInPart = reader.onlyLength()
            Word.DIE_DELAY -> delayInPart = reader.onlyLength()
            Word.PROPERTY -> while (reader.next() != Token.CLOSE) role = reader.word?.let { ROLES[it] } ?: role
            else -> return false
        }
        return true
    }

    private fun ruleElement(word: Word): Boolean {
        when (word) {
            Word.SOLDER_MASK_MARGIN -> maskMargin = reader.unlessZeroOnce(reader.onlyLength())
            Word.SOLDER_PASTE_MARGIN -> pasteMargin = reader.unlessZeroOnce(reader.onlyLength())
            Word.SOLDER_PASTE_MARGIN_RATIO -> pasteMarginRatio = reader.unlessZeroOnce(reader.onlyDouble())
            Word.CLEARANCE -> clearance = reader.unlessZeroOnce(reader.onlyLength())
            else -> return false
        }
        return true
    }

    private fun readDrill() {
        var hasWidth = false
        while (reader.next() != Token.CLOSE) {
            if (reader.token == Token.OPEN) reader.next()
            reader.run {
                when {
                    token == Token.NUMBER -> {
                        drillSize = Point(if (hasWidth) drillSize.x else currentLength(), currentLength())
                        hasWidth = true
                    }
                    word == Word.OVAL -> isSlot = true
                    word == Word.OFFSET -> main = main.copy(offset = onlyPoint())
                    else -> unexpected()
                }
            }
        }
        if (kind != Pad.Kind.PLATED_HOLE && kind != Pad.Kind.HOLE) drillSize = Point.ZERO
    }

    /** Reads the net, for which older files give the number and the name. What does not fit together is no net. */
    private fun readNet() {
        if (reader.next() != Token.NUMBER) {
            net = frame.net(reader.netName(reader.currentName()))
            reader.close()
            return
        }
        val numbered = frame.netNumbers[reader.currentInt()]
        val name = reader.netName(reader.anyText())
        net = when {
            numbered == null -> frame.net(name)
            frame.netName(numbered) == name -> numbered
            else -> Nets.NONE
        }
        reader.close()
    }

    /** Reads what one of the lists for a [shape] says; null for another list. */
    private fun shapePart(word: Word, shape: PadShape): PadShape? = when (word) {
        Word.SIZE -> shape.copy(size = reader.onlyPoint())
        Word.RECT_DELTA -> shape.copy(delta = reader.onlyPoint())
        Word.ROUNDRECT_RRATIO -> shape.copy(cornerRatio = reader.onlyDouble().coerceIn(0.0, LARGEST_CORNER_RATIO))
        Word.CHAMFER_RATIO -> {
            val ratio = reader.onlyDouble()
            shape.copy(chamferRatio = ratio, kind = if (ratio > 0) PadShape.Kind.CHAMFERED_RECTANGLE else shape.kind)
        }
        Word.CHAMFER -> {
            val corners = buildSet {
                while (reader.next() != Token.CLOSE) add(reader.word?.let { CORNERS[it] } ?: reader.unexpected())
            }
            shape.copy(chamfered = corners, kind = if (corners.isEmpty()) shape.kind else PadShape.Kind.CHAMFERED_RECTANGLE)
        }
        Word.THERMAL_WIDTH, Word.THERMAL_BRIDGE_WIDTH -> shape.copy(spokeWidth = reader.onlyLength())
        Word.THERMAL_BRIDGE_ANGLE -> shape.copy(ownSpokeAngle = reader.onlyAngle())
        Word.THERMAL_GAP -> shape.copy(thermalGap = reader.onlyLength())
        Word.OPTIONS -> options(shape)
        Word.PRIMITIVES -> shape.copy(primitives = primitives())
        else -> null
    }

    /** Reads the shape on one layer, which is like [plain] but for what the file says. */
    private fun layerShape(plain: PadShape): PadShape {
        var shape = plain.copy(offset = Point.ZERO, delta = Point.ZERO, ownSpokeAngle = null)
        reader.lists {
            shape = when (it) {
                Word.SHAPE -> shape.copy(kind = reader.oneOf(SHAPES).also { reader.close() })
                Word.OFFSET -> shape.copy(offset = reader.onlyPoint())
                Word.ZONE_CONNECT -> shape.copy(zoneJoin = reader.zoneJoin())
                Word.CLEARANCE -> shape.copy(clearance = reader.onlyLength())
                Word.TENTING -> shape.also { _ -> hole.read(it) }
                else -> shapePart(it, shape) ?: reader.unexpected()
            }
        }
        return shape
    }

    private fun options(plain: PadShape): PadShape {
        var shape = plain
        reader.lists {
            reader.next()
            when (it) {
                Word.ANCHOR -> shape = when (reader.word) {
                    Word.CIRCLE -> shape.copy(anchor = PadShape.Kind.CIRCLE)
                    Word.RECT -> shape.copy(anchor = PadShape.Kind.RECTANGLE)
                    else -> shape
                }
                Word.CLEARANCE -> isHullInZones = reader.word == Word.CONVEXHULL
                else -> reader.unexpected()
            }
            reader.close()
        }
        return shape
    }

    private fun primitives(): List<PadPrimitive> = buildList {
        reader.lists {
            if (!isShape(it)) reader.unexpected()
            val graphic = reader.shape(it, frame, keepsCorners = false).graphic
            val isGuide = it == Word.GR_BBOX || it == Word.GR_VECTOR
            add(PadPrimitive(graphic.figure, graphic.stroke.width, graphic.fill.kind != Fill.Kind.NONE, isGuide))
        }
    }

    private fun withOldSpokes(shape: PadShape): PadShape {
        val isOld = reader.version <= Versions.LAST_SQUARE_SPOKES && shape.kind == PadShape.Kind.CUSTOM
        return if (isOld && shape.ownSpokeAngle == null && shape.isRound) shape.copy(ownSpokeAngle = STRAIGHT_SPOKES) else shape
    }

    /** The [shape], or a tiny one where it has no size. */
    private fun sized(shape: PadShape): PadShape {
        if (shape.size.x > 0 && shape.size.y > 0) return shape
        reader.warnings += "pad $number has no size"
        return shape.copy(size = Point(SMALLEST_SIZE, SMALLEST_SIZE))
    }

    private companion object {
        const val SMALLEST_SIZE = 1000
        const val LARGEST_CORNER_RATIO = 0.5
    }
}
