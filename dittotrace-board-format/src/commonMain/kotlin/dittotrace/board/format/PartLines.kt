package dittotrace.board.format

import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.FootprintOverrides
import dittotrace.board.ZoneJoin
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.format.Words
import dittotrace.drawing.format.values
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.normalized
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.yaml.ValueKind
import dittotrace.yaml.cleaned

/** `10,20 turned 90 back`: where a part is. */
internal object PlaceForm : Words() {
    val at = first("x,y", ValueKind.PLACE)
    val angle = word("turned", ValueKind.ANGLE)
    val isOnBack = word("back")
    val scale = word("scaled", ValueKind.NUMBER and ValueKind.NUMBER)
    val isLocked = word("locked")
    val isPlaced = word("placed")
}

/** What a part says for its pads in place of the board. */
internal object OverrideForm : Words() {
    val clearance = length("clearance")
    val maskMargin = length("mask-margin")
    val pasteMargin = length("paste-margin")
    val pasteMarginRatio = number("paste-share")
    val zoneJoin = word("joins", ValueKind.choice(ZoneJoin.entries))

    fun of(overrides: FootprintOverrides) = dittotrace.yaml.LineValues(this).also {
        it[clearance] = overrides.clearance
        it[maskMargin] = overrides.maskMargin
        it[pasteMargin] = overrides.pasteMargin
        it[pasteMarginRatio] = overrides.pasteMarginRatio
        it[zoneJoin] = overrides.zoneJoin
    }

    fun read(node: dittotrace.yaml.YamlNode): FootprintOverrides = node.values(dittotrace.yaml.LineValues(this)).let {
        FootprintOverrides(it[clearance], it[maskMargin], it[pasteMargin], it[pasteMarginRatio], it[zoneJoin])
    }
}

/** What a part can be left out of, by the words for it. */
internal val LEFT_OUT = mapOf(
    "schematic" to Footprint.Attribute.BOARD_ONLY,
    "placement" to Footprint.Attribute.NOT_IN_POSITION_FILES,
    "parts list" to Footprint.Attribute.NOT_IN_BOM,
    "simulation" to Footprint.Attribute.NOT_IN_SIMULATION,
)

/** How a field stands that neither the footprint nor the part says anything about: out of sight, in the middle of the part. */
internal fun unsaidField(name: String, id: Uuid): FootprintField = FootprintField(
    name,
    BoardText(id, StyledText("", UNSAID_FORMAT), Point.ZERO, Layer.FRONT_FABRICATION),
    isVisible = false,
)

/** The angle of a text that is level on the board, for a part turned by [rotation], as seen from its front. */
internal fun levelAngle(rotation: Angle, isOnBack: Boolean): Angle = (if (isOnBack) rotation + Angle.HALF else -rotation).normalized()

/** This field turned from [before] to [after] where nobody sees or has moved it and it is kept upright: such texts are level on the board. */
internal fun FootprintField.levelled(before: Angle, after: Angle): FootprintField {
    val format = text.content.format
    val isSettled = isVisible || !format.isKeptUpright || text.at != Point.ZERO ||
        (format.angle - before).normalized().cleaned() != Angle.ZERO
    return if (isSettled) this else copy(text = text.copy(content = text.content.copy(format = format.copy(angle = after))))
}

private val UNSAID_FORMAT = TextFormat(Point(1_270_000, 1_270_000), thickness = 150_000, isKeptUpright = true)
