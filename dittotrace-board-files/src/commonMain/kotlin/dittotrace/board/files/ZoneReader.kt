package dittotrace.board.files

import dittotrace.board.Nets
import dittotrace.board.RepeatOptions
import dittotrace.board.RuleArea
import dittotrace.board.RuleArea.PlacementSource
import dittotrace.board.Zone
import dittotrace.board.ZoneFill
import dittotrace.board.ZoneJoin
import dittotrace.board.ZoneStyle
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.anyId
import dittotrace.files.anyText
import dittotrace.files.flagOr
import dittotrace.files.lists
import dittotrace.files.oneOf
import dittotrace.files.onlyAngle
import dittotrace.files.onlyDouble
import dittotrace.files.onlyFlag
import dittotrace.files.onlyInt
import dittotrace.files.onlyLength
import dittotrace.files.onlyText
import dittotrace.files.open
import dittotrace.files.parts
import dittotrace.files.unexpected
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.inflateWithCorridors
import dittotrace.geometry.isNotEmpty
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.displayOrder

private val EDGES = ZONE_EDGES.entries.associate { Word.valueOf(it.value.uppercase()) to it.key }

private val MODES = mapOf(
    Word.HATCH to ZoneStyle.Mode.HATCH,
    Word.THIEVING to ZoneStyle.Mode.THIEVING,
    Word.SEGMENT to ZoneStyle.Mode.SOLID,
    Word.POLYGON to ZoneStyle.Mode.SOLID,
)

private val CORNERS = mapOf(
    Word.NONE to ZoneStyle.Corners.SHARP,
    Word.CHAMFER to ZoneStyle.Corners.CHAMFERED,
    Word.FILLET to ZoneStyle.Corners.ROUND,
)

private val PATTERNS = ZoneStyle.Thieving.Pattern.entries.associateBy { Word.valueOf(it.name) }

private val ALLOWED = mapOf(Word.ALLOWED to false, Word.NOT_ALLOWED to true)

private val TEARDROPS = mapOf(Word.PADVIA to Zone.Teardrop.AT_PAD, Word.TRACK_END to Zone.Teardrop.AT_TRACK_END)

/** Reads a zone; null for one without corners. */
internal fun KicadReader.zone(frame: ReadFrame): Zone? = ZoneReader(this, frame).read()

/** Reads where the pattern on a layer starts, and adds it to [offsets] where there is none for the layer. */
internal fun KicadReader.hatchOffset(frame: ReadFrame, offsets: MutableMap<Layer, Point>) {
    var layer = Layer.UNDEFINED
    var offset = Point.ZERO
    lists {
        when (it) {
            Word.LAYER -> layer = onlyLayer(frame)
            Word.HATCH_POSITION -> {
                offset = xy()
                close()
            }
            else -> unexpected()
        }
    }
    if (layer !in offsets) offsets[layer] = offset
}

private class ZoneReader(private val reader: KicadReader, private val frame: ReadFrame) {
    private val head = ItemHead(reader)
    private var layers = LayerSet.NONE
    private var net = Nets.NONE
    private var name = ""
    private var priority = 0
    private var style = ZoneStyle(edge = ZoneStyle.Edge.PLAIN)
    private var rule: RuleArea? = null
    private var teardrop: Zone.Teardrop? = null
    private val hatchOffsets = linkedMapOf<Layer, Point>()
    private var isFilled = false
    private val contours = mutableListOf<Polyline>()
    private val fills = linkedMapOf<Layer, PolygonSet>()
    private val islands = mutableMapOf<Layer, MutableSet<Int>>()

    /** Whether the fill is drawn with a pen of the smallest width, as in older files. */
    private var hasPen = reader.version < Versions.FILLS_WITHOUT_STROKE

    fun read(): Zone? {
        reader.parts { if (!head.read(it) && !mainPart(it) && !fillPart(it)) reader.unexpected() }
        if (contours.isEmpty()) return null
        if (hasPen && rule == null && style.minWidth > 0) {
            for (fill in fills.values) fill.inflateWithCorridors(style.minWidth / 2, CornerStyle.ROUNDED, FILL_ERROR)
        }
        val outline = Polygon(contours)
        val isOnNet = layers.intersects(LayerSet.ALL_COPPER) && rule == null
        val isUnnamedTeardrop = teardrop != null && !head.hasId
        return Zone(
            if (isUnnamedTeardrop) Uuid.ofName(teardropName(outline)) else head.id,
            outline,
            layers,
            if (isOnNet) net else Nets.NONE,
            name,
            priority,
            style,
            rule,
            teardrop,
            hatchOffsets,
            isFilled,
            fills.mapValues { ZoneFill(it.value, islands[it.key].orEmpty()) },
            head.isLocked,
            head.properties,
        ).withStyle(style)
    }

    private val firstLayer: Layer get() = layers.displayOrder().firstOrNull() ?: Layer.UNDEFINED

    /** Teardrops are written without an id, which has to be the same each time they are read. */
    private fun teardropName(outline: Polygon) = buildString {
        append("teardrop:").append(firstLayer.fileName)
        for (line in outline.contours) for (i in line.indices) append(";${line[i].x},${line[i].y}")
    }

    private fun mainPart(word: Word): Boolean {
        when (word) {
            Word.NET -> net = reader.onlyNet(frame)
            Word.NET_NAME -> {
                val name = reader.anyText()
                if (name.isNotEmpty()) net = frame.net(name)
                reader.close()
            }
            Word.LAYER -> layers = LayerSet.of(reader.onlyLayer(frame))
            Word.LAYERS -> layers = reader.onlyLayers(frame)
            Word.NAME -> name = reader.anyText().also { reader.close() }
            Word.PRIORITY -> priority = reader.onlyInt()
            Word.PROPERTY -> reader.hatchOffset(frame, hatchOffsets)
            Word.HATCH -> style = style.copy(edge = reader.oneOf(EDGES), edgePitch = reader.onlyLength())
            Word.CONNECT_PADS -> reader.parts {
                style = when (it) {
                    Word.YES -> style.copy(padJoin = ZoneJoin.SOLID)
                    Word.NO -> style.copy(padJoin = ZoneJoin.NONE)
                    Word.THRU_HOLE_ONLY -> style.copy(padJoin = ZoneJoin.SPOKES_FOR_HOLES)
                    Word.CLEARANCE -> style.copy(clearance = reader.onlyLength())
                    else -> reader.unexpected()
                }
            }
            Word.MIN_THICKNESS -> style = style.copy(minWidth = reader.onlyLength())
            Word.ATTR -> reader.lists {
                if (it != Word.TEARDROP) reader.unexpected()
                reader.lists { part ->
                    if (part != Word.TYPE) reader.unexpected()
                    teardrop = reader.oneOf(TEARDROPS)
                    reader.close()
                }
            }
            Word.KEEPOUT -> readKeepout()
            Word.PLACEMENT -> readPlacement()
            else -> return false
        }
        return true
    }

    private fun fillPart(word: Word): Boolean {
        when (word) {
            Word.FILL -> readStyle()
            Word.FILLED_AREAS_THICKNESS -> if (!reader.onlyFlag()) hasPen = false
            Word.POLYGON -> {
                reader.open(Word.PTS)
                val line = reader.outline()
                // A last corner on the first is left out.
                line.isClosed = false
                line.isClosed = true
                reader.close()
                if (line.isNotEmpty()) contours += line
            }
            Word.FILLED_POLYGON -> readFill()
            // Fills made of single lines are made anew.
            Word.FILL_SEGMENTS -> reader.skip()
            else -> return false
        }
        return true
    }

    private fun readFill() {
        var layer = firstLayer
        var isIsland = false
        var line = Polyline()
        reader.lists {
            when (it) {
                Word.LAYER -> layer = reader.onlyLayer(frame)
                Word.ISLAND -> isIsland = reader.flagOr(true)
                Word.PTS -> line = reader.outline()
                else -> reader.unexpected()
            }
        }
        val fill = fills.getOrPut(layer) { PolygonSet() }
        if (isIsland) islands.getOrPut(layer) { mutableSetOf() } += fill.outlineCount
        fill.addOutline(line)
    }

    private fun readKeepout() {
        var area = (rule ?: RuleArea()).copy(forbidsPads = false, forbidsFootprints = false)
        reader.lists {
            val isForbidden = reader.oneOf(ALLOWED)
            reader.close()
            area = when (it) {
                Word.TRACKS -> area.copy(forbidsTracks = isForbidden)
                Word.VIAS -> area.copy(forbidsVias = isForbidden)
                Word.PADS -> area.copy(forbidsPads = isForbidden)
                Word.COPPERPOUR -> area.copy(forbidsFills = isForbidden)
                Word.FOOTPRINTS -> area.copy(forbidsFootprints = isForbidden)
                else -> reader.unexpected()
            }
        }
        rule = area
    }

    private fun readPlacement() {
        var area = rule ?: RuleArea()
        reader.lists {
            area = when (it) {
                Word.ENABLED -> area.copy(placesFootprints = reader.onlyFlag())
                Word.SHEETNAME -> area.copy(source = PlacementSource.Sheet(reader.onlyText()))
                Word.COMPONENT_CLASS -> area.copy(source = PlacementSource.ComponentClass(reader.onlyText()))
                Word.GROUP -> area.copy(source = PlacementSource.OfGroup(reader.onlyText()))
                Word.LINK -> area.copy(repetition = repetition())
                else -> reader.unexpected()
            }
        }
        rule = area
    }

    private fun repetition(): RuleArea.Repetition {
        val link = reader.anyId()
        var options = RepeatOptions()
        reader.lists {
            options = when (it) {
                Word.PLACEMENT -> options.copy(placement = reader.onlyFlag())
                Word.ROUTING -> options.copy(routing = reader.onlyFlag())
                Word.CONNECTED_ROUTING -> options.copy(onlyConnectedRouting = reader.onlyFlag())
                Word.OTHER_ITEMS -> options.copy(otherItems = reader.onlyFlag())
                Word.GROUP_ITEMS -> options.copy(groupsItems = reader.onlyFlag())
                Word.LOCKED_ITEMS -> options.copy(lockedItems = reader.onlyFlag())
                Word.ANCHOR -> options.copy(anchor = reader.anyId().also { reader.close() })
                else -> reader.unexpected()
            }
        }
        return RuleArea.Repetition(link, options)
    }

    private fun readStyle() = reader.parts {
        when (it) {
            Word.YES -> isFilled = true
            Word.MODE -> {
                val mode = reader.oneOf(MODES)
                if (mode == ZoneStyle.Mode.THIEVING && reader.version < Versions.THIEVING) reader.fail("this file is too old for thieving")
                style = style.copy(mode = mode)
                reader.close()
            }
            Word.ARC_SEGMENTS -> reader.skip()
            Word.THERMAL_GAP -> style = style.copy(thermalGap = reader.onlyLength())
            Word.THERMAL_BRIDGE_WIDTH -> style = style.copy(spokeWidth = reader.onlyLength())
            Word.SMOOTHING -> {
                val corners = reader.oneOf(CORNERS)
                if (rule == null) style = style.copy(corners = corners)
                reader.close()
            }
            Word.RADIUS -> {
                val radius = reader.onlyLength()
                if (rule == null) style = style.copy(cornerRadius = radius)
            }
            Word.ISLAND_REMOVAL_MODE -> {
                val islands = ZoneStyle.Islands.entries.getOrNull(reader.onlyInt())
                style = style.copy(islands = islands ?: style.islands)
            }
            Word.ISLAND_AREA_MIN -> style = style.copy(minIslandArea = reader.onlyLength() * UNITS_PER_MILLIMETRE)
            Word.THIEVING -> style = style.copy(thieving = thieving())
            else -> style = style.copy(hatch = hatched(it))
        }
    }

    private fun hatched(word: Word): ZoneStyle.Hatch {
        val hatch = style.hatch
        return when (word) {
            Word.HATCH_THICKNESS -> hatch.copy(width = reader.onlyLength())
            Word.HATCH_GAP -> hatch.copy(gap = reader.onlyLength())
            Word.HATCH_ORIENTATION -> hatch.copy(angle = reader.onlyAngle())
            Word.HATCH_SMOOTHING_LEVEL -> hatch.copy(smoothing = reader.onlyDouble().toInt())
            Word.HATCH_SMOOTHING_VALUE -> hatch.copy(smoothingValue = reader.onlyDouble())
            Word.HATCH_BORDER_ALGORITHM -> hatch.copy(hasWideBorder = reader.oneOf(BORDERS).also { reader.close() })
            Word.HATCH_MIN_HOLE_AREA -> hatch.copy(minHoleRatio = reader.onlyDouble())
            else -> reader.unexpected()
        }
    }

    private fun thieving(): ZoneStyle.Thieving {
        if (reader.version < Versions.THIEVING) reader.fail("this file is too old for thieving")
        var thieving = style.thieving
        fun size(usual: Int) = reader.onlyLength().takeIf { it > 0 } ?: usual
        reader.lists {
            thieving = when (it) {
                Word.TYPE -> thieving.copy(pattern = reader.oneOf(PATTERNS).also { reader.close() })
                Word.SIZE -> thieving.copy(size = size(thieving.size))
                Word.GAP -> thieving.copy(gap = size(thieving.gap))
                Word.WIDTH -> thieving.copy(lineWidth = size(thieving.lineWidth))
                Word.STAGGER -> thieving.copy(isStaggered = reader.onlyFlag())
                Word.ORIENTATION -> thieving.copy(angle = reader.onlyAngle())
                else -> reader.unexpected()
            }
        }
        return thieving
    }

    private companion object {
        val BORDERS = mapOf(Word.HATCH_THICKNESS to true, Word.MIN_THICKNESS to false)

        /** How far the round corners of a widened fill may be off. */
        const val FILL_ERROR = 2500
    }
}
