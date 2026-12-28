package dittotrace.footprint.checks

import dittotrace.board.BoardDrawing
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.CURVE_ERROR
import dittotrace.board.Footprint
import dittotrace.board.PlacedPad
import dittotrace.board.anchoredAt
import dittotrace.drawing.toPolyline
import dittotrace.footprints.FootprintStyle
import dittotrace.footprints.bodyBox
import dittotrace.footprints.firstPad
import dittotrace.footprints.sizeAsItLies
import dittotrace.footprints.withPinMark
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.geometry.toList
import dittotrace.model.Layer
import dittotrace.model.Severity
import kotlin.math.abs

/** What is wrong with the drawings of the part, its place and its model. */
internal class PartInspection(private val footprint: Footprint, private val style: FootprintStyle) {
    private val numbered = footprint.pads.filter { it.canHaveNumber && it.number.isNotEmpty() }
    private val padMiddle = footprint.pads.filter { it.canHaveNumber }
        .fold(Box.EMPTY) { box, pad -> box.merged(PlacedPad(pad, Transform()).box) }.center

    fun faults(): List<FootprintFault> {
        if (numbered.isEmpty() || Footprint.Attribute.BOARD_ONLY in footprint) return emptyList()
        return listOfNotNull(pinMark(), place(), body(), model())
    }

    /** Only a part that fits in either way needs a mark. Those with two pads are often the same both ways. */
    private fun pinMark(): FootprintFault? {
        val first = footprint.firstPad ?: return null
        if (numbered.size <= 2 || !fitsBothWays() || !looksTheSameBothWays()) return null
        val marked = FootprintFix("Mark pin ${first.number}") { footprint.withPinMark(style) }
        val text = "Nothing on the silkscreen shows where pin ${first.number} is"
        return FootprintFault(
            FootprintFault.Kind.NO_PIN_MARK,
            Severity.WARNING,
            text,
            listOf(first.id),
            first.at,
            Layer.FRONT_SILK,
            fix = marked,
        )
    }

    private fun Point.turned() = padMiddle * 2 - this

    private fun Point.isNear(other: Point) = abs(x - other.x) <= ALIKE && abs(y - other.y) <= ALIKE

    /** Whether the part turned by a half lies on the pads as well, but with other pins on some of them. */
    private fun fitsBothWays(): Boolean {
        val opposite = numbered.map { pad ->
            numbered.find { it.at.isNear(pad.at.turned()) && it.kind == pad.kind && it.sizeAsItLies().isNear(pad.sizeAsItLies()) }
        }
        return null !in opposite && numbered.indices.any { numbered[it].number != opposite[it]?.number }
    }

    private val BoardDrawing.isOnSilk: Boolean get() = when (this) {
        is BoardShape -> layer == Layer.FRONT_SILK
        is BoardText -> layer == Layer.FRONT_SILK
        else -> false
    }

    private fun looksTheSameBothWays(): Boolean {
        val silk = footprint.drawings.filter { it.isOnSilk }
        if (silk.any { it is BoardText }) return false
        val points = silk.filterIsInstance<BoardShape>().flatMap { it.figure.toPolyline(CURVE_ERROR).points.toList() }
        return points.all { point -> points.any { it.isNear(point.turned()) } }
    }

    /** Machines take the origin for the middle of the part. Parts with pins through the board have pin 1 there. */
    private fun place(): FootprintFault? {
        if (footprint.mounting != Footprint.Mounting.SURFACE) return null
        val middles = listOfNotNull(padMiddle, footprint.bodyBox()?.center)
        if (middles.any { abs(it.x) <= OFF && abs(it.y) <= OFF }) return null
        val fix = FootprintFix("Put the origin in the middle") { footprint.anchoredAt(middles.last()).copy(transform = Transform()) }
        val text = "The origin is not in the middle of the part, where machines take it to be"
        return FootprintFault(FootprintFault.Kind.OFF_CENTER, Severity.WARNING, text, emptyList(), Point.ZERO, fix = fix)
    }

    private fun body(): FootprintFault? = FootprintFault(
        FootprintFault.Kind.NO_BODY,
        Severity.WARNING,
        "The outline of the part is not on the fabrication layer",
        emptyList(),
        Point.ZERO,
        Layer.FRONT_FABRICATION,
    ).takeIf { !footprint.isDrawnOn(Layer.FRONT_FABRICATION) && !footprint.isDrawnOn(Layer.BACK_FABRICATION) }

    private fun model(): FootprintFault? =
        FootprintFault(FootprintFault.Kind.NO_MODEL, Severity.WARNING, "The part has no 3D model", emptyList(), Point.ZERO)
            .takeIf { footprint.models.isEmpty() }

    private companion object {
        /** Lengths that differ by less are the same to the eye. */
        const val ALIKE = 20_000
        const val OFF = 100_000
    }
}
