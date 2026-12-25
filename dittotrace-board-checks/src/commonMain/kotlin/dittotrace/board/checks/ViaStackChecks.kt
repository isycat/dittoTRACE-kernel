package dittotrace.board.checks

import dittotrace.board.Generator
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.StackLayer
import dittotrace.board.Via
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.intersect
import dittotrace.model.Layer
import dittotrace.model.copperStack
import dittotrace.syntax.formatPlaces

/** Holes that are too deep for their width, and microvias through what no laser gets through. */
internal object BoreCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.HOLE_ASPECT_RATIO, BoardCheck.MICROVIA_CROSSES_CORE, BoardCheck.MICROVIA_SPANS_DIELECTRICS)
    override val kinds = listOf(ConstraintKind.HOLE_ASPECT_RATIO)

    private const val CORE = "core"
    private const val THOUSANDTHS = 1000.0
    private const val PLACES = 2

    override fun check(item: PlacedItem, desk: Desk) {
        when {
            item is ViaItem -> checkVia(item, desk)
            item is PadItem && item.item.kind == Pad.Kind.PLATED_HOLE -> {
                val width = item.item.stack.drill?.size?.let { minOf(it.x, it.y) } ?: 0
                checkRatio(item, width, desk) { depth(desk.scope.board.stackup.layers) }
            }
        }
    }

    private fun checkVia(item: ViaItem, desk: Desk) {
        val via = item.item
        val stack = desk.scope.board.stackup.layers
        val first = stack.indexOfFirst { it.layer == via.first || it.layer == via.last }
        val last = stack.indexOfLast { it.layer == via.first || it.layer == via.last }
        if (first < 0 || last == first) return
        val between = stack.subList(first + 1, last)
        if (via.kind == Via.Kind.MICRO) checkMicrovia(item, between, desk)
        checkRatio(item, desk.scope.drill(item), desk) {
            val isFrontOuter = stack[first].layer.isOuterCopper
            val isBackOuter = stack[last].layer.isOuterCopper
            val (from, to) = if (isBackOuter && !isFrontOuter) stack[last] to stack[first] else stack[first] to stack[last]
            val isThroughBoth = via.kind != Via.Kind.MICRO && isFrontOuter == isBackOuter
            depth(between) + from.thickness + (if (isThroughBoth) to.thickness else 0)
        }
    }

    private fun depth(layers: List<StackLayer>): Int =
        layers.sumOf { if (it.kind == StackLayer.Kind.COPPER || it.kind == StackLayer.Kind.DIELECTRIC) it.thickness else 0 }

    private fun checkMicrovia(item: ViaItem, between: List<StackLayer>, desk: Desk) {
        val dielectrics = between.filter { it.kind == StackLayer.Kind.DIELECTRIC }
        val span = "between ${item.item.first.fileName} and ${item.item.last.fileName}"
        fun say(check: BoardCheck, message: String) =
            desk.report(check, listOf(item), Place(item.place), item.item.first, message = message)
        if (dielectrics.any { it.typeName == CORE }) {
            say(BoardCheck.MICROVIA_CROSSES_CORE, "The stackup gives the dielectric $span as core")
        }
        if (dielectrics.size > 1) {
            say(BoardCheck.MICROVIA_SPANS_DIELECTRICS, "The stackup gives ${dielectrics.size} dielectrics $span")
        }
    }

    private inline fun checkRatio(item: PlacedItem, width: Int, desk: Desk, depth: () -> Int) {
        if (width <= 0 || !desk.wants(BoardCheck.HOLE_ASPECT_RATIO) || !desk.scope.book.has(ConstraintKind.HOLE_ASPECT_RATIO)) return
        val verdict = desk.verdict(ConstraintKind.HOLE_ASPECT_RATIO, item)
        if (verdict.isIgnored || !verdict.hasMost || verdict.most <= 0) return
        val limit = verdict.most / THOUSANDTHS
        val ratio = depth().toDouble() / width
        if (ratio <= limit) return
        val message = "Aspect ratio ${formatPlaces(ratio, PLACES)} exceeds the ${formatPlaces(limit, PLACES)} limit"
        val layer = if (item is ViaItem) item.item.first else item.layers.firstOrNull() ?: Layer.UNDEFINED
        desk.report(BoardCheck.HOLE_ASPECT_RATIO, listOf(item), Place(item.place), layer, rule = verdict.rule, message = message)
    }
}

/** Microvias on top of each other: too many, or not filled. */
internal object MicroviaStackCheck : BoardWideCheck() {
    override val finds = listOf(BoardCheck.MICROVIA_STACK_DEPTH, BoardCheck.MICROVIA_STACK_NOT_FILLED)
    override val kinds = listOf(ConstraintKind.MICROVIA_STACK_DEPTH)

    override fun isTouchedBy(item: PlacedItem): Boolean = item is ViaItem && item.item.kind == Via.Kind.MICRO

    override fun check(desk: Desk) {
        val isUsuallyFilled = desk.scope.board.setup.vias.isFilled
        for (stack in desk.scope.facts.microviaStacks.stacks) {
            val vias = stack.mapNotNull { desk.scope.view[ItemKey(it)] as? ViaItem }
            val top = vias.firstOrNull() ?: continue
            val verdict = desk.verdict(ConstraintKind.MICROVIA_STACK_DEPTH, top, null, top.item.first)
            if (!verdict.isIgnored && verdict.hasMost && vias.size > verdict.most) {
                val message = "Stack is ${vias.size} hops deep, limit is ${verdict.most}"
                desk.report(
                    BoardCheck.MICROVIA_STACK_DEPTH,
                    listOf(top),
                    Place(top.place),
                    top.item.first,
                    rule = verdict.rule,
                    message = message,
                )
            }
            for (via in vias) {
                if (via.item.stack.isFilled ?: isUsuallyFilled) continue
                desk.report(BoardCheck.MICROVIA_STACK_NOT_FILLED, listOf(via), Place(via.place), via.item.first)
            }
        }
    }
}

/** Vias that were made together: microvias that do not reach all through their stack, and fields of vias that overlap. */
internal object GeneratorCheck : BoardWideCheck() {
    override val finds = listOf(BoardCheck.MALFORMED_MICROVIA_STACK_SPAN, BoardCheck.VIA_STITCH_OVERLAP)

    override fun isTouchedBy(item: PlacedItem): Boolean = item is ViaItem && item.item.kind == Via.Kind.MICRO

    override fun isOutdated(scope: CheckScope, older: CheckScope): Boolean {
        var isOutdated = false
        scope.board.items.changesSince(older.board.items) { _, before, after ->
            if (before is Generator || after is Generator) isOutdated = true
        }
        return isOutdated
    }

    override fun check(desk: Desk) {
        val made = ArrayList<Pair<Int, Generator>>()
        desk.scope.board.items.forEach { handle, item -> if (item is Generator) made += handle to item }
        for ((handle, stack) in made) if (stack.type == Generator.VIA_STACK) checkSpan(handle, stack, desk)
        checkFields(made.filter { it.second.type == Generator.VIA_STITCH }, desk)
    }

    private fun Generator.text(name: String): String? = (values[name] as? Generator.Text)?.text

    private fun checkSpan(handle: Int, stack: Generator, desk: Desk) {
        val board = desk.scope.board
        val vias = stack.members.mapNotNull { id -> board.handles[id]?.let(board.items::find) as? Via }.filter { it.kind == Via.Kind.MICRO }
        if (vias.isEmpty()) return
        val copper = board.layers.enabled.copperStack()
        fun place(name: String) = stack.text(name)?.let(Layer::ofFileName)?.let(copper::indexOf) ?: -1
        val from = place("start_layer")
        val to = place("end_layer")
        val span = minOf(from, to) until maxOf(from, to)
        val steps = vias.map { via ->
            val ends = listOf(copper.indexOf(via.first), copper.indexOf(via.last))
            ends.min().takeIf { ends.max() == it + 1 && it in span }
        }
        val isWhole = from >= 0 && to >= 0 && from != to && null !in steps && steps.size == span.count() && steps.toSet().size == steps.size
        if (isWhole) return
        val at = (stack.values["position"] as? Generator.Place)?.at ?: vias.first().at
        desk.report(
            BoardCheck.MALFORMED_MICROVIA_STACK_SPAN,
            emptyList(),
            Place(at),
            stack.layer,
            ids = listOf(stack.id),
            keys = listOf(ItemKey(handle)),
        )
    }

    private fun checkFields(fields: List<Pair<Int, Generator>>, desk: Desk) {
        for ((i, one) in fields.withIndex()) {
            for (two in fields.subList(i + 1, fields.size)) {
                val common = overlap(one.second, two.second) ?: continue
                desk.report(
                    BoardCheck.VIA_STITCH_OVERLAP,
                    emptyList(),
                    Place(common.box.center),
                    one.second.layer,
                    ids = listOf(one.second.id, two.second.id),
                    keys = listOf(ItemKey(one.first), ItemKey(two.first)),
                )
            }
        }
    }

    /** What two fields of one net both cover. */
    private fun overlap(one: Generator, two: Generator): PolygonSet? {
        val net = one.text("net_name")
        if (net.isNullOrEmpty() || two.text("net_name") != net) return null
        val common = one.outline()
        val other = two.outline()
        if (common == null || other == null) return null
        common.intersect(other)
        return common.takeIf { it.outlineCount > 0 }
    }

    private fun Generator.outline(): PolygonSet? = (values["outline"] as? Generator.Path)?.let { PolygonSet(it.line) }
}
