package dittotrace.board.fixes

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.ItemKey
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.checks.Violation
import dittotrace.board.editing.ChangeItems
import dittotrace.board.editing.ItemProperty
import dittotrace.board.editing.PropertyBearer
import dittotrace.board.editing.SetProperty
import dittotrace.board.find
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.Verdict
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.maths.rounded

/** Gives items the size nearest to theirs that the rules of [book] allow, and texts the side they are read from. */
internal class Sizer(private val book: RuleBook) {
    private val board: Board get() = book.facts.board
    private val judge = Judge(book)

    fun tries(violation: Violation): Sequence<Try> {
        val key = violation.items.firstOrNull() ?: return emptySequence()
        val item = board.items.find(key) ?: return emptySequence()
        return when (item) {
            is Via -> ofVia(key, item, violation)
            is Track, is BoardShape -> ofLine(key, item, violation)
            is BoardText -> ofText(key, item, violation)
            else -> emptySequence()
        }
    }

    private fun ofVia(key: ItemKey, via: Via, violation: Violation): Sequence<Try> = when (violation.check) {
        BoardCheck.VIA_DIAMETER -> sequence {
            val width = allowed(violation, ConstraintKind.VIA_DIAMETER, via.width()) ?: return@sequence
            set(Fix.Kind.SET_DIAMETER, key, ItemProperty.VIA_DIAMETER to width)
            set(Fix.Kind.SET_DIAMETER, key, ItemProperty.VIA_DRILL to via.drill + width - via.width(), ItemProperty.VIA_DIAMETER to width)
        }
        BoardCheck.HOLE_SIZE, BoardCheck.MICROVIA_HOLE_SIZE -> sequence {
            val drill = allowed(violation, ConstraintKind.HOLE_SIZE, via.drill) ?: return@sequence
            set(Fix.Kind.SET_HOLE, key, ItemProperty.VIA_DRILL to drill)
            // The ring stays as wide as it was.
            set(Fix.Kind.SET_HOLE, key, ItemProperty.VIA_DIAMETER to via.width() + drill - via.drill, ItemProperty.VIA_DRILL to drill)
        }
        BoardCheck.ANNULAR_WIDTH -> sequence {
            val ring = allowed(violation, ConstraintKind.ANNULAR_WIDTH, (via.width() - via.drill) / 2) ?: return@sequence
            set(Fix.Kind.SET_DIAMETER, key, ItemProperty.VIA_DIAMETER to via.drill + 2 * ring)
            set(Fix.Kind.SET_HOLE, key, ItemProperty.VIA_DRILL to via.width() - 2 * ring)
        }
        else -> emptySequence()
    }

    private fun ofLine(key: ItemKey, item: BoardItem, violation: Violation): Sequence<Try> = sequence {
        val (kind, width) = when {
            violation.check == BoardCheck.TRACK_WIDTH && item is Track -> ConstraintKind.TRACK_WIDTH to item.width
            violation.check == BoardCheck.LINE_WIDTH && item is BoardShape -> ConstraintKind.LINE_WIDTH to item.graphic.stroke.width
            else -> return@sequence
        }
        set(Fix.Kind.SET_WIDTH, key, ItemProperty.LINE_WIDTH to (allowed(violation, kind, width) ?: return@sequence))
    }

    private fun ofText(key: ItemKey, text: BoardText, violation: Violation): Sequence<Try> = sequence {
        val format = text.content.format
        when (violation.check) {
            BoardCheck.LINE_WIDTH -> allowed(violation, ConstraintKind.LINE_WIDTH, format.thickness)?.let { pen ->
                write(Fix.Kind.SET_WIDTH, key, text, format.copy(thickness = pen, isBold = false))
            }
            BoardCheck.TEXT_HEIGHT -> allowed(violation, ConstraintKind.TEXT_HEIGHT, format.size.y)?.let { height ->
                val size = Point((format.size.x.toDouble() * height / maxOf(1, format.size.y)).rounded(), height)
                write(Fix.Kind.SET_HEIGHT, key, text, format.copy(size = size))
            }
            BoardCheck.MIRRORED_TEXT_ON_FRONT_LAYER, BoardCheck.UNMIRRORED_TEXT_ON_BACK_LAYER ->
                write(Fix.Kind.MIRROR_TEXT, key, text, format.copy(isMirrored = !format.isMirrored))
            else -> Unit
        }
    }

    /** The size nearest to [actual] that the rules allow where they do not allow that. */
    private fun allowed(violation: Violation, kind: ConstraintKind, actual: Int): Int? {
        val item = book.facts.view[violation.items.first()] ?: return null
        val verdict: Verdict = judge.verdict(kind, item, null, violation.layer)
        return when {
            verdict.hasLeast && actual < verdict.least -> verdict.least
            verdict.hasMost && actual > verdict.most -> verdict.most
            else -> null
        }
    }

    private suspend fun SequenceScope<Try>.set(kind: Fix.Kind, key: ItemKey, vararg values: Pair<ItemProperty, Int>) {
        val changed = values.fold(board as Board?) { now, (property, value) ->
            now?.changedBy(SetProperty(setOf(PropertyBearer(key)), property, value))
        }
        if (changed != null) yield(Try(kind, changed))
    }

    private suspend fun SequenceScope<Try>.write(kind: Fix.Kind, key: ItemKey, text: BoardText, format: TextFormat) {
        val written = text.copy(content = text.content.copy(format = format), drawn = null)
        board.changedBy(ChangeItems(mapOf(key to written)))?.let { yield(Try(kind, it)) }
    }
}
