package dittotrace.board.checks

import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.GeneratedTable
import dittotrace.board.ItemKey
import dittotrace.board.Net
import dittotrace.board.TableBody
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.FramePage
import dittotrace.drawing.FramePart
import dittotrace.drawing.partsOn
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** Items on copper layers that the board does not have. */
internal object DisabledLayerCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.DISABLED_LAYER_ITEM)

    override fun check(item: PlacedItem, desk: Desk) {
        val missing = LayerSet.ALL_COPPER - desk.scope.copper
        val layer = when (item) {
            is ZoneItem, is FootprintItem -> null
            is ViaItem -> listOf(item.item.first, item.item.last).find { it in missing }
            is PadItem -> if (item.item.stack.drill == null) (item.item.layers and missing).firstOrNull() else null
            else -> (item.layers and missing).firstOrNull()
        } ?: return
        desk.report(BoardCheck.DISABLED_LAYER_ITEM, listOf(item), Place(item.place), detail = "layer ${desk.scope.facts.layerName(layer)}")
    }
}

/** What rules say of single items, and is not so. */
internal object AssertionCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.ASSERTION_FAILURE)
    override val kinds = listOf(ConstraintKind.ASSERTION)

    override fun isNeeded(scope: CheckScope): Boolean = scope.book.has(ConstraintKind.ASSERTION)

    override fun check(item: PlacedItem, desk: Desk) = desk.judge.forEachFailedAssertion(item) { rule, _, layer ->
        desk.report(BoardCheck.ASSERTION_FAILURE, listOf(item), Place(item.place), layer, rule.title, rule)
    }
}

private const val VARIABLE = "\${"
private val WARNING_MARK = Regex("""(^|[^\\])\$\{DRC_WARNING\s*([^}]*)\}""")
private val ERROR_MARK = Regex("""(^|[^\\])\$\{DRC_ERROR\s*([^}]*)\}""")
private val UNRESOLVED = Regex("""(^|[^\\])\$\{[\s\S]*\}""")

/** The faults that a text itself says there are, as `${DRC_ERROR no fuse}`. */
private fun marksIn(text: String): List<Pair<BoardCheck, String>> {
    if (VARIABLE !in text) return emptyList()
    return listOf(BoardCheck.GENERIC_WARNING to WARNING_MARK, BoardCheck.GENERIC_ERROR to ERROR_MARK).flatMap { (check, mark) ->
        mark.findAll(text).map { check to it.groupValues[2] }
    }
}

private val TEXT_CHECKS = listOf(BoardCheck.UNRESOLVED_VARIABLE, BoardCheck.GENERIC_WARNING, BoardCheck.GENERIC_ERROR)

/** Texts that tell of faults, or with variables that stand for nothing. */
internal object TextVariableCheck : ItemCheck() {
    override val finds = TEXT_CHECKS

    override fun check(item: PlacedItem, desk: Desk) {
        if (item !is DrawnItem) return
        val texts = desk.scope.view.texts
        val footprint = item.footprint
        if (item.key.part == ItemKey.Part.FIELD && footprint != null) {
            val field = footprint.fields[item.key.index]
            return check(item, field.value, desk) { texts.shown(footprint, field, showsEscapes = true) }
        }
        when (val source = item.item) {
            is BoardText -> checkText(item, source.content.text, source.layer, desk)
            is BoardTextBox -> checkText(item, source.content.text, source.layer, desk)
            is Dimension -> checkText(item, source.text.content.text, source.layer, desk)
            is BoardTable -> checkCells(item, source.body, source.layer, desk)
            is GeneratedTable -> checkCells(item, source.body, source.layer, desk)
            else -> Unit
        }
    }

    private fun checkText(item: DrawnItem, text: String, layer: Layer, desk: Desk) =
        check(item, text, desk) { desk.scope.view.texts.shown(text, layer, item.footprint, showsEscapes = true) }

    private fun checkCells(item: DrawnItem, body: TableBody, layer: Layer, desk: Desk) = body.cells.forEachIndexed { i, cell ->
        val text = cell.box.content.text
        check(item, text, desk) {
            desk.scope.view.texts.shownInCell(text, layer, i / body.columnCount, i % body.columnCount, showsEscapes = true)
        }
    }

    private inline fun check(item: DrawnItem, raw: String, desk: Desk, shown: () -> String) {
        if (VARIABLE !in raw) return
        val layer = item.layers.firstOrNull() ?: Layer.UNDEFINED
        val marks = marksIn(raw)
        for ((check, text) in marks) desk.report(check, listOf(item), Place(item.place), layer, message = text)
        if (marks.isEmpty() && UNRESOLVED.containsMatchIn(shown())) {
            desk.report(BoardCheck.UNRESOLVED_VARIABLE, listOf(item), Place(item.place), layer)
        }
    }
}

/** The texts of the drawing sheet about the board. */
internal object FrameTextCheck : BoardWideCheck() {
    override val finds = TEXT_CHECKS

    private const val PROGRAM = "dittoTRACE"
    private const val UNITS_PER_MILLIMETRE = 1e6

    override fun isNeeded(scope: CheckScope): Boolean = scope.frame != null

    override fun isTouchedBy(item: PlacedItem): Boolean = item is FootprintItem

    override fun isOutdated(scope: CheckScope, older: CheckScope): Boolean {
        val now = scope.board
        val before = older.board
        return now.titleBlock != before.titleBlock || now.paper != before.paper || now.variables != before.variables ||
            now.variants != before.variants
    }

    override fun check(desk: Desk) {
        val frame = desk.scope.frame ?: return
        val page = FramePage(desk.scope.board.paper, isFirst = true, UNITS_PER_MILLIMETRE)
        val texts = desk.scope.view.texts
        for (part in frame.partsOn(page) { texts.shownOnFrame(it, PROGRAM, showsEscapes = true) }) {
            val shape = part.shape as? FramePart.Shape.Text ?: continue
            val marks = marksIn(shape.text)
            for ((check, text) in marks) desk.report(check, emptyList(), Place(shape.at), message = "$text (in drawing sheet)")
            if (marks.isEmpty() && UNRESOLVED.containsMatchIn(shape.text)) {
                desk.report(BoardCheck.UNRESOLVED_VARIABLE, emptyList(), Place(shape.at))
            }
        }
    }
}

/** Net classes that ask for what there is not, or that rules cannot name. */
internal object NetClassCheck : BoardWideCheck() {
    override val finds = listOf(BoardCheck.MISSING_TUNING_PROFILE, BoardCheck.GENERIC_WARNING)

    override fun isTouchedBy(item: PlacedItem): Boolean = false

    override fun check(desk: Desk) {
        val netClasses = desk.scope.facts.netClasses
        val profiles = desk.scope.settings.tuningProfiles.mapTo(HashSet()) { it.name }
        for ((name, netClass) in netClasses.classes) {
            val profile = netClass.tuningProfile
            if (profile.isEmpty() || profile in profiles) continue
            val detail = "Net Class: $name, Tuning Profile: $profile"
            desk.report(BoardCheck.MISSING_TUNING_PROFILE, emptyList(), Place(Point.ZERO), detail = detail)
        }
        for (name in (netClasses.classes.keys + netClasses.default.name).sorted()) {
            // The quote after it would be a part of the name.
            if (!name.endsWith('\\')) continue
            val message = "Net class '$name' cannot be used in rules; its clearance and width are not checked"
            desk.report(BoardCheck.GENERIC_WARNING, emptyList(), Place(Point.ZERO), message = message)
        }
    }
}
