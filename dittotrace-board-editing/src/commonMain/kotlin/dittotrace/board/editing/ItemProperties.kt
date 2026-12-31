package dittotrace.board.editing

import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.BoardItem
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardTableCell
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.GeneratedTable
import dittotrace.board.Pad
import dittotrace.board.Track
import dittotrace.board.UnusedRings
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneStyle
import dittotrace.board.editing.PropertyOwner.BARCODE
import dittotrace.board.editing.PropertyOwner.CELL
import dittotrace.board.editing.PropertyOwner.DIMENSION
import dittotrace.board.editing.PropertyOwner.FOOTPRINT
import dittotrace.board.editing.PropertyOwner.GENERATED_TABLE
import dittotrace.board.editing.PropertyOwner.PAD
import dittotrace.board.editing.PropertyOwner.PICTURE
import dittotrace.board.editing.PropertyOwner.RULE_AREA
import dittotrace.board.editing.PropertyOwner.SHAPE
import dittotrace.board.editing.PropertyOwner.TABLE
import dittotrace.board.editing.PropertyOwner.TARGET
import dittotrace.board.editing.PropertyOwner.TEXT
import dittotrace.board.editing.PropertyOwner.TEXT_BOX
import dittotrace.board.editing.PropertyOwner.TRACK
import dittotrace.board.editing.PropertyOwner.VIA
import dittotrace.board.editing.PropertyOwner.ZONE
import dittotrace.drawing.LineStyle
import dittotrace.geometry.Point

/** The kinds of items that properties are copied from and to. */
enum class PropertyOwner {
    TRACK,
    VIA,
    PAD,
    SHAPE,
    TEXT,
    TEXT_BOX,
    DIMENSION,
    ZONE,
    RULE_AREA,
    FOOTPRINT,
    TABLE,
    GENERATED_TABLE,
    CELL,
    TARGET,
    PICTURE,
    BARCODE,
    ;

    companion object {
        /** The kind of [bearer], an item of a board, a field or a cell of a table. Null for one without properties to copy. */
        internal fun of(bearer: Any): PropertyOwner? = when (bearer) {
            is Track -> TRACK
            is Via -> VIA
            is Pad -> PAD
            is BoardShape -> SHAPE
            is BoardText, is FootprintField -> TEXT
            is BoardTextBox -> TEXT_BOX
            is Dimension -> DIMENSION
            is Zone -> if (bearer.rule != null) RULE_AREA else ZONE
            is Footprint -> FOOTPRINT
            is BoardTable -> TABLE
            is GeneratedTable -> GENERATED_TABLE
            is BoardTableCell -> CELL
            is AlignmentTarget -> TARGET
            is BoardPicture -> PICTURE
            is Barcode -> BARCODE
            else -> null
        }

        /** The kind of [item], null for one without properties to copy. */
        fun of(item: BoardItem): PropertyOwner? = of(item as Any)
    }
}

/**
 * A property that one item can take over from another, whether they are of one kind or not. What makes an item that very one, as its
 * place, net and number, is not among them.
 */
enum class ItemProperty(internal val accesses: Accesses<*>) {
    LAYER(layerOf(SHAPE, TEXT, TEXT_BOX, DIMENSION, TABLE, GENERATED_TABLE, TARGET, PICTURE, BARCODE)),

    /** Apart from the layer of drawings, since a track is on copper. */
    TRACK_LAYER(layerOf(TRACK)),
    LINE_WIDTH(
        on(
            TRACK to access<Track, _>({ width }, { withWidth(it) }),
            SHAPE to stroke({ width }, { copy(width = it) }),
            TABLE to tableBody({ border.width }, { copy(border = border.copy(width = it)) }),
            GENERATED_TABLE to tableBody({ border.width }, { copy(border = border.copy(width = it)) }),
            TARGET to access<AlignmentTarget, _>({ width }, { copy(width = it) }),
        ),
    ),
    LINE_STYLE(on(SHAPE to stroke({ if (style == LineStyle.DEFAULT) LineStyle.SOLID else style }, { copy(style = it) }))),
    FILL(on(SHAPE to access<BoardShape, _>({ fillKind }, { withFill(it) }, { canBeFilled }))),
    MASK_OPENING(
        on(
            TRACK to access<Track, _>({ hasMaskOpening }, { withMask(it, maskMargin) }, { layer.isOuterCopper }),
            SHAPE to access<BoardShape, _>({ hasMaskOpening }, { copy(hasMaskOpening = it) }, { layer.isOuterCopper }),
        ),
    ),
    MASK_MARGIN(
        on(
            TRACK to access<Track, _>({ maskMargin }, { withMask(hasMaskOpening, it) }, { layer.isOuterCopper }),
            SHAPE to access<BoardShape, _>({ maskMargin }, { copy(maskMargin = it) }, { layer.isOuterCopper }),
            PAD to access<Pad, _>({ maskMargin }, { copy(maskMargin = it) }),
        ),
    ),

    FONT(textFormat({ face?.takeUnless { hasStrokeFace } }, { copy(face = it) })),
    TEXT_WIDTH(textFormat({ size.x }, { copy(size = Point(it, size.y)) })),
    TEXT_HEIGHT(textFormat({ size.y }, { copy(size = Point(size.x, it)) })),
    TEXT_THICKNESS(textFormat({ thickness }, { copy(thickness = it) })),
    BOLD(textFormat({ isBold }, { copy(isBold = it) })),
    ITALIC(textFormat({ isItalic }, { copy(isItalic = it) })),
    HORIZONTAL_ALIGN(textFormat({ horizontal }, { copy(horizontal = it) })),
    VERTICAL_ALIGN(textFormat({ vertical }, { copy(vertical = it) }).only(TEXT, TEXT_BOX, CELL)),
    KEPT_UPRIGHT(textFormat({ isKeptUpright }, { copy(isKeptUpright = it) }).only(TEXT)),
    KNOCKOUT(
        on(
            TEXT to access<Any, _>({ textOf(this).isKnockout }, { withText(this) { text -> text.copy(isKnockout = it) } }),
            TEXT_BOX to access<BoardTextBox, _>({ isKnockout }, { copy(isKnockout = it) }),
            CELL to access<BoardTableCell, _>({ box.isKnockout }, { copy(box = box.copy(isKnockout = it)) }),
            BARCODE to access<Barcode, _>({ isKnockout }, { copy(isKnockout = it) }),
        ),
    ),
    VISIBILITY(
        on(
            TEXT to access<Any, _>({
                (this as? FootprintField)?.isVisible
            }, { withVisibility(this, it) }, { this is FootprintField }),
        ),
    ),

    BORDER(on(TEXT_BOX to access<BoardTextBox, _>({ hasBorder }, { copy(hasBorder = it) }))),
    BORDER_WIDTH(on(TEXT_BOX to access<BoardTextBox, _>({ border.width }, { copy(border = border.copy(width = it)) }))),
    BORDER_STYLE(on(TEXT_BOX to access<BoardTextBox, _>({ border.style }, { copy(border = border.copy(style = it)) }))),
    MARGINS(
        on(
            TEXT_BOX to access<BoardTextBox, _>({ margins }, { copy(margins = it, drawn = null) }),
            CELL to access<BoardTableCell, _>({ box.margins }, { copy(box = box.copy(margins = it, drawn = null)) }),
        ),
    ),

    TABLE_BORDER(tables({ hasBorder }, { copy(hasBorder = it) })),
    TABLE_HEADER_LINE(tables({ hasHeaderLine }, { copy(hasHeaderLine = it) })),
    TABLE_BORDER_STYLE(tables({ border.style }, { copy(border = border.copy(style = it)) })),
    TABLE_BORDER_COLOR(on(TABLE to tableBody({ border.color }, { copy(border = border.copy(color = it)) }))),
    TABLE_ROW_LINES(tables({ hasRowLines }, { copy(hasRowLines = it) })),
    TABLE_COLUMN_LINES(tables({ hasColumnLines }, { copy(hasColumnLines = it) })),
    SEPARATOR_WIDTH(tables({ separators.width }, { copy(separators = separators.copy(width = it)) })),
    SEPARATOR_STYLE(tables({ separators.style }, { copy(separators = separators.copy(style = it)) })),
    SEPARATOR_COLOR(on(TABLE to tableBody({ separators.color }, { copy(separators = separators.copy(color = it)) }))),

    UNIT(dimensionValue({ unit }, { copy(unit = it) })),
    UNIT_STYLE(dimensionValue({ unitStyle }, { copy(unitStyle = it) })),
    PRECISION(dimensionValue({ precision }, { copy(precision = it) })),
    DROPPED_ZEROS(dimensionValue({ dropsZeros }, { copy(dropsZeros = it) })),
    ARROW_DIRECTION(on(DIMENSION to access<Dimension, _>({ arrowsPointOut }, { withArrows(it) }, { kind is Dimension.Straight }))),
    DIMENSION_LINE_WIDTH(dimensionLines({ width }, { copy(width = it) }) { true }),
    ARROW_LENGTH(dimensionLines({ arrowLength }, { copy(arrowLength = it) }) { it != Dimension.Center }),
    EXTENSION_OFFSET(dimensionLines({ extensionOffset }, { copy(extensionOffset = it) }) { it != Dimension.Center }),
    TEXT_PLACE(dimensionLines({ textPlace }, { copy(textPlace = it) }) { it !is Dimension.Leader }),

    VIA_DIAMETER(on(VIA to access<Via, _>({ width() }, { withWidth(it) }, isRight = { isPossible }))),
    VIA_DRILL(on(VIA to access<Via, _>({ drill }, { withDrill(it) }, isRight = { isPossible }))),
    FRONT_TENTING(viaFinish({ front.hasMask }, { copy(front = front.copy(hasMask = it)) })),
    BACK_TENTING(viaFinish({ back.hasMask }, { copy(back = back.copy(hasMask = it)) })),
    FRONT_COVERING(viaFinish({ front.isCovered }, { copy(front = front.copy(isCovered = it)) })),
    BACK_COVERING(viaFinish({ back.isCovered }, { copy(back = back.copy(isCovered = it)) })),
    FRONT_PLUGGING(viaFinish({ front.isPlugged }, { copy(front = front.copy(isPlugged = it)) })),
    BACK_PLUGGING(viaFinish({ back.isPlugged }, { copy(back = back.copy(isPlugged = it)) })),
    CAPPING(viaFinish({ isCapped }, { copy(isCapped = it) })),
    FILLING(viaFinish({ isFilled }, { copy(isFilled = it) })),

    /** Which rings a hole keeps on layers where nothing joins it. */
    UNUSED_RINGS(
        on(
            VIA to access<Via, _>({ stack.unusedRings }, { copy(stack = stack.copy(unusedRings = it), zoneLayers = null) }),
            PAD to access<Pad, _>(
                { stack.unusedRings },
                { copy(stack = stack.copy(unusedRings = it), zoneLayers = null) },
                { kind == Pad.Kind.PLATED_HOLE },
                { stack.unusedRings != UnusedRings.ONLY_ENDS },
            ),
        ),
    ),

    PAD_CLEARANCE(on(PAD to access<Pad, _>({ clearance }, { copy(clearance = it) }))),
    PAD_PASTE_MARGIN(on(PAD to access<Pad, _>({ pasteMargin }, { copy(pasteMargin = it) }))),
    PAD_PASTE_RATIO(on(PAD to access<Pad, _>({ pasteMarginRatio }, { copy(pasteMarginRatio = it) }))),
    PAD_ZONE_JOIN(padShape({ zoneJoin }, { copy(zoneJoin = it) })),
    PAD_SPOKE_WIDTH(padShape({ spokeWidth }, { copy(spokeWidth = it) })),
    PAD_SPOKE_ANGLE(padShape({ spokeAngle }, { copy(ownSpokeAngle = it) })),
    PAD_THERMAL_GAP(padShape({ thermalGap }, { copy(thermalGap = it) })),

    PART_HEIGHT(on(FOOTPRINT to access<Footprint, _>({ height }, { copy(height = it) }))),
    FOOTPRINT_CLEARANCE(footprintOverride({ clearance }, { copy(clearance = it) })),
    FOOTPRINT_PASTE_MARGIN(footprintOverride({ pasteMargin }, { copy(pasteMargin = it) })),
    FOOTPRINT_PASTE_RATIO(footprintOverride({ pasteMarginRatio }, { copy(pasteMarginRatio = it) })),
    FOOTPRINT_ZONE_JOIN(footprintOverride({ zoneJoin }, { copy(zoneJoin = it) })),

    ZONE_MODE(zoneStyle({ mode }, { copy(mode = it) }) { true }),
    HATCH_ANGLE(hatch({ angle }, { copy(angle = it) })),
    HATCH_WIDTH(hatch({ width }, { copy(width = it) }) { hatch.width >= minWidth }),
    HATCH_GAP(hatch({ gap }, { copy(gap = it) }) { hatch.gap >= minWidth }),
    HATCH_HOLE_RATIO(hatch({ minHoleRatio }, { copy(minHoleRatio = it) })),
    HATCH_SMOOTHING(hatch({ smoothing }, { copy(smoothing = it) })),
    HATCH_SMOOTHING_VALUE(hatch({ smoothingValue }, { copy(smoothingValue = it) })),
    THIEVING_PATTERN(thieving({ pattern }, { copy(pattern = it) })),
    THIEVING_SIZE(thieving({ size }, { copy(size = it) }) { it != ZoneStyle.Thieving.Pattern.HATCH }),
    THIEVING_GAP(thieving({ gap }, { copy(gap = it) })),
    THIEVING_LINE_WIDTH(thieving({ lineWidth }, { copy(lineWidth = it) }) { it == ZoneStyle.Thieving.Pattern.HATCH }),
    THIEVING_STAGGER(thieving({ isStaggered }, { copy(isStaggered = it) })),
    THIEVING_ANGLE(thieving({ angle }, { copy(angle = it) })),
    ISLANDS(zoneStyle({ islands }, { copy(islands = it) }) { mode != ZoneStyle.Mode.THIEVING }),
    MIN_ISLAND_AREA(
        zoneStyle({ minIslandArea }, { copy(minIslandArea = it) }) {
            mode != ZoneStyle.Mode.THIEVING && islands == ZoneStyle.Islands.REMOVE_SMALL
        },
    ),
    FORBIDDEN_TRACKS(ruleArea({ forbidsTracks }, { copy(forbidsTracks = it) })),
    FORBIDDEN_VIAS(ruleArea({ forbidsVias }, { copy(forbidsVias = it) })),
    FORBIDDEN_PADS(ruleArea({ forbidsPads }, { copy(forbidsPads = it) })),
    FORBIDDEN_FILLS(ruleArea({ forbidsFills }, { copy(forbidsFills = it) })),
    FORBIDDEN_FOOTPRINTS(ruleArea({ forbidsFootprints }, { copy(forbidsFootprints = it) })),

    TARGET_SIZE(on(TARGET to access<AlignmentTarget, _>({ size }, { copy(size = it) }))),
    TARGET_SLANT(on(TARGET to access<AlignmentTarget, _>({ isSlanted }, { copy(isSlanted = it) }))),
    BARCODE_WIDTH(on(BARCODE to access<Barcode, _>({ size.x }, { withSize(width = it) }))),
    BARCODE_HEIGHT(on(BARCODE to access<Barcode, _>({ size.y }, { withSize(height = it) }))),
    BARCODE_TEXT(on(BARCODE to access<Barcode, _>({ showsText }, { copy(showsText = it) }))),
    ;

    /** The kinds of items that have it. */
    val owners: Set<PropertyOwner> get() = accesses.byOwner.keys

    companion object {
        /** What is copied where nothing else is chosen. */
        val USUAL: Set<ItemProperty> = setOf(
            LAYER, LINE_WIDTH, FILL, MASK_OPENING, MASK_MARGIN, FONT, TEXT_WIDTH, TEXT_HEIGHT, TEXT_THICKNESS, BOLD, ITALIC, LINE_STYLE,
            VIA_DIAMETER, VIA_DRILL, ZONE_MODE, TABLE_BORDER_STYLE,
        )

        /** What an item of the kind [from] can give one of the kind [to]. */
        fun between(from: PropertyOwner, to: PropertyOwner): List<ItemProperty> = entries.filter { from in it.owners && to in it.owners }
    }
}
