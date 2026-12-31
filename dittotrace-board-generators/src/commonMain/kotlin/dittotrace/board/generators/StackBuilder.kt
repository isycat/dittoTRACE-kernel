package dittotrace.board.generators

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Conductor
import dittotrace.board.Drill
import dittotrace.board.ItemKey
import dittotrace.board.Nets
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.Verdict
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.nets.NetClass
import kotlin.random.Random

/** A key for items that are not on the board yet. */
private val NOWHERE = ItemKey(-1)

/** Works out the vias and tracks of stacks of microvias by the rules of [book]. */
internal class StackBuilder(private val book: RuleBook, private val random: Random) {
    private val facts = book.facts
    private val board: Board get() = facts.board
    private val judge by lazy(LazyThreadSafetyMode.NONE) { Judge(book) }

    /** What [stack] is made of on [net]. That is nothing where the board does not have its layers. */
    fun build(stack: ViaStack, net: Int): List<Conductor> {
        val hops = stack.layers(board).zipWithNext()
        val netClass = facts.netClass(net).values
        val usual = facts.netClass(Nets.NONE).values
        val form = if (stack.hasClassSize) classForm(netClass, usual) else form(stack.diameter, stack.drill, usual)
        val vias = hops.mapIndexed { i, (from, to) -> via(stack, form, i, net, from to to) }
        if (!stack.isStaggered) return vias
        val tracks = (0 until hops.lastIndex).mapNotNull { i ->
            val a = stack.place(i)
            val b = stack.place(i + 1)
            if (a == b) null else track(a, b, hops[i].second, net, netClass.trackWidth ?: usual.trackWidth ?: 0)
        }
        return vias + tracks
    }

    private class Form(val diameter: Int, val drill: Int)

    private fun form(diameter: Int?, drill: Int?, usual: NetClass) = Form(diameter ?: usual.viaDiameter ?: 0, drill ?: usual.viaDrill ?: 0)

    private fun classForm(netClass: NetClass, usual: NetClass) = form(netClass.microviaDiameter, netClass.microviaDrill, usual)

    private fun via(stack: ViaStack, form: Form, number: Int, net: Int, layers: Pair<Layer, Layer>): Via {
        val at = stack.place(number)
        val (from, to) = layers
        val isCapped = stack.isCapped && (from.isOuterCopper || to.isOuterCopper)
        val isDown = to.isBelow(from)
        val first = if (isDown) from else to
        val last = if (isDown) to else from
        fun of(form: Form) = PadStack(
            PadShape(size = Point(form.diameter, form.diameter)),
            Drill(Point(form.drill, form.drill), first = first, last = last),
        ).copy(isFilled = !stack.isStaggered || stack.isFilled || isCapped, isCapped = isCapped)
        val via = Via(Uuid.random(random), at, of(form), Via.Kind.MICRO, first, last, net)
        if (!stack.hasClassSize) return via
        val item = ViaItem(NOWHERE, via)
        val diameter = judge.verdict(ConstraintKind.VIA_DIAMETER, item).nearestTo(form.diameter)
        val drill = judge.verdict(ConstraintKind.HOLE_SIZE, item).nearestTo(form.drill)
        return via.copy(stack = of(Form(diameter, drill)))
    }

    private fun track(a: Point, b: Point, layer: Layer, net: Int, usual: Int): TrackSegment {
        val track = TrackSegment(Uuid.random(random), a, b, usual, layer, net)
        val verdict = judge.verdict(ConstraintKind.TRACK_WIDTH, TrackItem(NOWHERE, track), null, layer)
        val width = if (verdict.isEmpty || verdict.isIgnored) usual else verdict.nearestTo(verdict.leastOrNone)
        return track.copy(width = maxOf(book.settings.least.trackWidth, width))
    }

    private val Verdict.leastOrNone: Int get() = if (hasLeast) least else 0

    /** What is wanted, or [usual] where nothing is, within the limits. */
    private fun Verdict.nearestTo(usual: Int): Int {
        val value = if (hasWanted) wanted else usual
        return maxOf(leastOrNone, if (hasMost) minOf(most, value) else value)
    }

    companion object {
        /** What tells the parts of one stack apart: the layers. */
        private fun placeOf(item: BoardItem): Pair<Layer, Layer?>? = when (item) {
            is Via -> item.first to item.last
            is TrackSegment -> item.layer to null
            else -> null
        }

        /** The [new] parts of a stack as changes of its [old] ones, or null where they are not on the same layers. */
        fun matched(old: List<BoardItem>, new: List<Conductor>): List<Conductor>? {
            if (old.size != new.size) return null
            val known = old.associateBy { placeOf(it) ?: return null }
            if (known.size != old.size) return null
            return new.map { item ->
                when (val before = known[placeOf(item)]) {
                    is Via -> before.copy(at = (item as Via).at, stack = item.stack, net = item.net)
                    is TrackSegment -> before.copy(
                        start = (item as TrackSegment).start,
                        end = item.end,
                        width = item.width,
                        net = item.net,
                    )
                    else -> return null
                }
            }
        }
    }
}
