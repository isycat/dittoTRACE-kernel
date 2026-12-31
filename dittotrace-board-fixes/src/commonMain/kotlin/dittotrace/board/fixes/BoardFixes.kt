package dittotrace.board.fixes

import dittotrace.board.Board
import dittotrace.board.ItemKey
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.checks.BoardReport
import dittotrace.board.checks.Violation
import dittotrace.board.editing.DeleteItems
import dittotrace.board.find
import dittotrace.board.rules.BoardCheck
import dittotrace.board.zones.ZoneFiller
import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.work.StopSign

/** A way to be rid of a fault, which was tried and found to work. */
class Fix(
    val kind: Kind,

    /** The board with the fix. */
    val board: Board,

    /** What the checks find on [board]. */
    val report: BoardReport,

    /** Whether zones have to be filled again, as they still are around what was there before. */
    val needsFilling: Boolean,
) {
    /** What is done, in words. */
    enum class Kind(val text: String) {
        MOVE_VIA("Move the via"),
        MOVE_TRACK("Move the track"),
        MOVE_TEXT("Move the text"),
        MOVE_PART("Move the part"),
        SET_WIDTH("Set the width to what the rules allow"),
        SET_HEIGHT("Set the height to what the rules allow"),
        SET_DIAMETER("Set the diameter to what the rules allow"),
        SET_HOLE("Set the hole to what the rules allow"),
        MIRROR_TEXT("Mirror the text"),
        REMOVE("Take it away"),
        FILL_ZONES("Fill the zones again"),
    }
}

/** An edit that may be a fix. */
internal class Try(val kind: Fix.Kind, val board: Board)

/**
 * Finds fixes for the faults of [report]. What it gives has been checked: the fault is gone, and there are no more faults of any
 * kind than before. One thread uses it at a time.
 */
class BoardFixes(private val report: BoardReport, private val stop: StopSign = StopSign.NEVER) {
    private val board: Board get() = report.book.facts.board
    private val mover by lazy { Mover(report.book) }
    private val sizer = Sizer(report.book)
    private val found: Map<BoardCheck, Int> = count(withZones = false, report)
    private val foundWithZones: Map<BoardCheck, Int> = count(withZones = true, report)

    /**
     * The fixes for [violation], the one that changes least first. They are looked for as they are asked for, so to offer just one
     * costs no more than to find it. There may be none.
     */
    fun of(violation: Violation): Sequence<Fix> {
        if (violation.items.any(::isZone)) return refilled()
        val tries = when (violation.check) {
            BoardCheck.DANGLING_TRACK, BoardCheck.DANGLING_VIA -> withoutLooseEnd(violation)
            BoardCheck.HOLES_AT_ONE_PLACE -> violation.items.asSequence().mapNotNull(::without)
            else -> sizer.tries(violation) + mover.tries(violation)
        }
        return tries.mapNotNull { checked(it, violation) }.distinctBy { it.kind }
    }

    private fun isZone(key: ItemKey): Boolean = board.items.find(key) is Zone

    private fun isWhole(key: ItemKey): Boolean = key.part == ItemKey.Part.WHOLE

    private fun refilled(): Sequence<Fix> = sequence {
        val filled = ZoneFiller(report.book, stop).fill().board
        val after = report.after(report.book.after(filled), stop)
        val counts = count(withZones = true, after)
        if (isBetter(foundWithZones, counts) && counts.values.sum() < foundWithZones.values.sum()) {
            yield(Fix(Fix.Kind.FILL_ZONES, filled, after, needsFilling = false))
        }
    }

    private fun checked(attempt: Try, violation: Violation): Fix? {
        stop.check()
        val after = report.after(report.book.after(attempt.board), stop)
        val counts = count(withZones = false, after)
        val isGone = (counts[violation.check] ?: 0) < (found[violation.check] ?: 0)
        if (!isGone || !isBetter(found, counts)) return null
        return Fix(attempt.kind, attempt.board, after, needsFilling = count(withZones = true, after) != counts)
    }

    private fun isBetter(before: Map<BoardCheck, Int>, after: Map<BoardCheck, Int>): Boolean =
        after.all { (check, count) -> count <= (before[check] ?: 0) }

    private fun count(withZones: Boolean, report: BoardReport): Map<BoardCheck, Int> {
        val items = report.book.facts.board.items
        return report.violations.filter {
            withZones || it.items.none { key -> items.find(key) is Zone }
        }.groupingBy { it.check }.eachCount()
    }

    /** Without the item with a loose end, and without what then has one only since that is gone. */
    private fun withoutLooseEnd(violation: Violation): Sequence<Try> = sequence {
        val old = loose(report)
        val gone = violation.items.take(1).filterTo(HashSet(), ::isWhole)
        var fresh: Set<ItemKey> = gone
        while (fresh.isNotEmpty()) {
            stop.check()
            val left = board.changedBy(DeleteItems(gone.mapTo(HashSet()) { it.handle })) ?: return@sequence
            fresh = loose(report.after(report.book.after(left), stop)) - old
            if (fresh.isEmpty()) yield(Try(Fix.Kind.REMOVE, left))
            gone += fresh
        }
    }

    private fun loose(report: BoardReport): Set<ItemKey> =
        report.violations.filter { it.check == BoardCheck.DANGLING_TRACK || it.check == BoardCheck.DANGLING_VIA }
            .mapNotNullTo(HashSet()) { it.items.firstOrNull()?.takeIf(::isWhole) }

    private fun without(key: ItemKey): Try? {
        if (!isWhole(key) || board.items.find(key) !is Via) return null
        return board.changedBy(DeleteItems(setOf(key.handle)))?.let { Try(Fix.Kind.REMOVE, it) }
    }
}

/** This board as [command] makes it, null where that can not be or does nothing. */
internal fun Board.changedBy(command: Command<Board>): Board? = (command.applyTo(this) as? Outcome.Done)?.design?.takeIf { it !== this }
