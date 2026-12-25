package dittotrace.board.files

import dittotrace.board.BoardText
import dittotrace.board.Dimension
import dittotrace.drawing.StyledText
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.anyText
import dittotrace.files.flagOr
import dittotrace.files.nextPart
import dittotrace.files.onlyInt
import dittotrace.files.onlyLength
import dittotrace.files.open
import dittotrace.files.parts
import dittotrace.files.unexpected
import dittotrace.geometry.Point
import dittotrace.geometry.distanceTo
import dittotrace.model.Layer
import dittotrace.syntax.Token

private val KINDS = mapOf(
    Word.ALIGNED to Dimension.Aligned(),
    Word.ORTHOGONAL to Dimension.Orthogonal(),
    Word.LEADER to Dimension.Leader(),
    Word.CENTER to Dimension.Center,
    Word.RADIAL to Dimension.Radial(),
)

/** Reads a dimension. All its places are on the board, also those of one in a footprint. */
internal fun KicadReader.dimension(frame: ReadFrame): Dimension = DimensionReader(this, frame).read()

private class DimensionReader(private val reader: KicadReader, private val frame: ReadFrame) {
    private val head = ItemHead(reader)
    private var kind: Dimension.Kind = Dimension.Aligned()
    private var isOld = false
    private var start = Point.ZERO
    private var end = Point.ZERO
    private var layer = Layer.DRAWINGS
    private var text: BoardText? = null
    private var value = Dimension.ValueStyle()
    private var lines = Dimension.LineStyle()

    fun read(): Dimension {
        while (reader.nextPart()) {
            // The length, which old files say first.
            if (reader.token == Token.NUMBER) continue
            when (reader.word) {
                Word.TYPE -> {
                    reader.next()
                    kind = KINDS[reader.word] ?: reader.unexpected()
                    reader.close()
                }
                // The first word of dimensions from before they had types.
                Word.WIDTH -> {
                    isOld = true
                    lines = lines.copy(width = reader.onlyLength())
                }
                Word.LAYER -> layer = reader.onlyLayer(frame)
                Word.GR_TEXT -> readText()
                Word.PTS -> {
                    start = reader.xy()
                    end = reader.xy()
                    reader.close()
                }
                Word.HEIGHT -> setHeight(reader.onlyLength())
                Word.LEADER_LENGTH -> {
                    val length = reader.onlyLength()
                    kind = (kind as? Dimension.Radial)?.copy(leaderLength = length) ?: kind
                }
                Word.ORIENTATION -> {
                    val isVertical = reader.onlyInt() > 0
                    kind = (kind as? Dimension.Orthogonal)?.copy(isVertical = isVertical) ?: kind
                }
                Word.FORMAT -> readValue()
                Word.STYLE -> readLines()
                Word.FEATURE1 -> start = firstPoint()
                Word.FEATURE2 -> end = firstPoint()
                Word.CROSSBAR -> readCrossbar()
                Word.ARROW1A, Word.ARROW1B, Word.ARROW2A, Word.ARROW2B -> reader.skip()
                else -> if (reader.word?.let(head::read) != true) reader.unexpected()
            }
        }
        val written = text ?: BoardText(head.id, StyledText("", UNSAID_TEXT), Point.ZERO, layer)
        val format = written.content.format
        val ownText = written.copy(
            id = head.id,
            content = written.content.copy(format = format.copy(angle = frame.toFrame(format.angle))),
            at = frame.toFrame(written.at),
            layer = layer,
        )
        return Dimension(
            head.id,
            kind,
            frame.toFrame(start),
            frame.toFrame(end),
            ownText,
            value,
            lines,
            head.isLocked,
            head.properties,
        )
    }

    private fun setHeight(height: Int) {
        kind = when (val now = kind) {
            is Dimension.Aligned -> now.copy(height = height)
            is Dimension.Orthogonal -> now.copy(height = height)
            else -> now
        }
    }

    private fun readText() {
        reader.next()
        if (reader.word == Word.LOCKED) {
            head.isLocked = true
            reader.next()
        }
        val parts = reader.textParts(withoutOldNames(reader.currentText()), frame, inFrame = false, layer = layer)
        layer = parts.layer
        text = parts.text()
        if (isOld) value = value.copy(unit = unitOf(parts.content.text))
    }

    private fun readValue() = reader.parts {
        value = when (it) {
            Word.PREFIX -> value.copy(prefix = onlyAnyText())
            Word.SUFFIX -> value.copy(suffix = onlyAnyText())
            Word.UNITS -> value.copy(unit = entry(Dimension.Unit.entries))
            Word.UNITS_FORMAT -> value.copy(unitStyle = entry(Dimension.UnitStyle.entries))
            Word.PRECISION -> value.copy(precision = entry(Dimension.Precision.entries))
            Word.OVERRIDE_VALUE -> value.copy(override = onlyAnyText())
            Word.SUPPRESS_ZEROES -> value.copy(dropsZeros = reader.flagOr(true))
            else -> reader.unexpected()
        }
    }

    private fun onlyAnyText() = reader.anyText().also { reader.close() }

    private fun <T> entry(entries: List<T>): T = entries[reader.onlyInt().coerceIn(entries.indices)]

    private fun readLines() {
        lines = lines.copy(keepsTextAligned = false)
        reader.parts {
            when (it) {
                Word.THICKNESS -> lines = lines.copy(width = reader.onlyLength())
                Word.ARROW_LENGTH -> lines = lines.copy(arrowLength = reader.onlyLength())
                Word.TEXT_POSITION_MODE -> lines = lines.copy(textPlace = entry(Dimension.TextPlace.entries))
                Word.EXTENSION_OFFSET -> lines = lines.copy(extensionOffset = reader.onlyLength())
                Word.KEEP_TEXT_ALIGNED -> lines = lines.copy(keepsTextAligned = reader.flagOr(true))
                Word.EXTENSION_HEIGHT -> {
                    val height = reader.onlyLength()
                    changeStraight({ copy(extensionHeight = height) }, { copy(extensionHeight = height) })
                }
                Word.ARROW_DIRECTION -> {
                    reader.next()
                    val pointsOut = reader.word == Word.OUTWARD
                    if (!pointsOut && reader.word != Word.INWARD) reader.unexpected()
                    changeStraight({ copy(arrowsPointOut = pointsOut) }, { copy(arrowsPointOut = pointsOut) })
                    reader.close()
                }
                Word.TEXT_FRAME -> {
                    val shape = entry(Dimension.Leader.Frame.entries)
                    kind = (kind as? Dimension.Leader)?.copy(frame = shape) ?: kind
                }
                else -> reader.unexpected()
            }
        }
    }

    private fun changeStraight(
        aligned: Dimension.Aligned.() -> Dimension.Aligned,
        orthogonal: Dimension.Orthogonal.() -> Dimension.Orthogonal,
    ) {
        kind = when (val now = kind) {
            is Dimension.Aligned -> now.aligned()
            is Dimension.Orthogonal -> now.orthogonal()
            else -> now
        }
    }

    /** Reads the first of the two points of a line of an old dimension. */
    private fun firstPoint(): Point {
        reader.open(Word.PTS)
        return reader.xy().also {
            reader.xy()
            reader.close()
            reader.close()
        }
    }

    /** Reads the line of an old dimension, which tells how far that is from what it measures. */
    private fun readCrossbar() {
        reader.open(Word.PTS)
        val last = reader.xy()
        val first = reader.xy()
        reader.close()
        reader.close()
        val height = start.distanceTo(first).toInt()
        setHeight(if ((first - start).cross(last - first) > 0) -height else height)
    }

    private companion object {
        /** The unit that an old text ends with. */
        fun unitOf(text: String): Dimension.Unit {
            val unit = text.trim().trimStart { it in "0123456789.,-+" }.trimStart().take(2).lowercase()
            return when (unit) {
                "mm" -> Dimension.Unit.MILLIMETRE
                "mi", "th" -> Dimension.Unit.MIL
                "in", "\"" -> Dimension.Unit.INCH
                else -> Dimension.Unit.INCH
            }
        }
    }
}
