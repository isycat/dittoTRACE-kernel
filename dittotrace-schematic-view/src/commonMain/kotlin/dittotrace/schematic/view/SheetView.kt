package dittotrace.schematic.view

import dittotrace.drawing.FontSource
import dittotrace.expressions.Surroundings
import dittotrace.expressions.VariableText
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.Point
import dittotrace.model.UuidPath
import dittotrace.schematic.BusEntry
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.NetFacts
import dittotrace.schematic.Note
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextBox

/**
 * The sheet at [path] as a [variant] of the design shows it: the box that each of its items is drawn in, and what is where. It
 * follows the schematic by [update], which looks only at items that changed and at those with texts that depend on others.
 */
class SheetView(
    val path: UuidPath,
    private val surroundings: Surroundings,
    private val variant: String = "",
    private var nets: NetFacts? = null,
    internal val fonts: FontSource = FontSource.NONE,
) {
    /** What is shown now. */
    lateinit var texts: SchematicTexts
        private set
    lateinit var place: SheetPlace
        private set
    lateinit var file: SheetFile
        private set
    internal lateinit var pens: Pens
        private set

    private var isStarted = false

    /** Whether the boxes of the items are known. They are worked out when first asked for. */
    private var isMeasured = false
    private val boxes = HashMap<Int, Box>()
    private var tree = BoxTree.EMPTY

    /** Whether there are nets with wires of another width than the usual one. */
    private var hasWidths = false

    /** The items whose size follows from texts or nets elsewhere. */
    private val dependent = HashSet<Int>()

    /** How many boxes were worked out. */
    internal var worked = 0
        private set

    val schematic: Schematic get() = texts.symbols.schematic

    /** Shows [schematic] with its [nets]. False where it has no such sheet, which leaves the view as it was. */
    fun update(schematic: Schematic, nets: NetFacts? = this.nets): Boolean {
        if (isStarted && schematic === this.schematic && nets === this.nets) return true
        val next = schematic.hierarchy[path] ?: return false
        val nextFile = schematic.fileAt(next) ?: return false
        val classes = schematic.settings.netClasses
        val hadWidths = hasWidths
        hasWidths = nets != null && classes.classes.values.any { it.wireWidth != null || it.busWidth != null }
        val isAsBefore = isMeasured && hadWidths == hasWidths && this.schematic.isDrawnLike(schematic) && file.symbols == nextFile.symbols
        val last = if (isAsBefore) file else null
        this.nets = nets
        texts = SchematicTexts(PlacedSymbols(schematic, variant, fonts), surroundings, nets)
        place = next
        file = nextFile
        isStarted = true
        pens = Pens(schematic.settings.style, classes.default) { nets?.classOf(next, it) }
        isMeasured = isAsBefore
        if (last != null) showChanged(last, nextFile)
        return true
    }

    private fun showChanged(last: SheetFile, nextFile: SheetFile) {
        val old = dependent.toList()
        nextFile.items.changesSince(last.items) { handle, _, after -> if (after == null) hide(handle) else show(handle, after) }
        for (handle in old) nextFile.items.find(handle)?.let { if (it === last.items.find(handle)) show(handle, it) }
    }

    private fun Schematic.isDrawnLike(other: Schematic) = settings === other.settings || settings == other.settings

    private fun boxOf(item: SchematicItem): Box =
        if (item is Symbol) SymbolDrawing(this, PlacedSymbol(place, item)).box() else texts.box(item, place, pens)

    private fun measure() {
        if (isMeasured) return
        isMeasured = true
        boxes.clear()
        dependent.clear()
        file.items.forEach { handle, item ->
            val box = boxOf(item)
            worked++
            if (!box.isEmpty) boxes[handle] = box
            if (isDependent(item)) dependent += handle
        }
        val handles = boxes.keys.sorted()
        tree = BoxTree.of(handles.map(boxes::getValue), handles.toIntArray())
    }

    private fun show(handle: Int, item: SchematicItem) {
        val box = boxOf(item)
        worked++
        if (isDependent(item)) dependent += handle else dependent -= handle
        val old = boxes[handle]
        if (old == box) return
        if (old != null) tree = tree.without(handle, old)
        if (box.isEmpty) {
            boxes -= handle
        } else {
            boxes[handle] = box
            tree = tree.with(handle, box)
        }
    }

    private fun hide(handle: Int) {
        dependent -= handle
        boxes.remove(handle)?.let { tree = tree.without(handle, it) }
    }

    /** The box that the item of [handle] is drawn in, empty for a group. */
    fun box(handle: Int): Box {
        measure()
        return boxes[handle] ?: Box.EMPTY
    }

    /** The box of all that is drawn. */
    val extent: Box get() {
        measure()
        return boxes.values.fold(Box.EMPTY) { sum, box -> sum.merged(box) }
    }

    /** The items whose boxes meet [area], in the order they came to the sheet. */
    fun near(area: Box): List<Int> {
        measure()
        val found = ArrayList<Int>()
        tree.forEach(area) { found += it }
        found.sort()
        return found
    }

    /** The items that a pointer at [p] is on, or within [tolerance] of. */
    fun hits(p: Point, tolerance: Int = 0): List<Int> =
        near(Box(p.x, p.y, p.x, p.y).inflated(tolerance)).filter { isHit(file.items[it], p, tolerance) }

    /** The items that are [area], or with [whole] those that are all in it. */
    fun hits(area: Box, whole: Boolean): List<Int> = near(area).filter { isHit(file.items[it], area, whole) }

    private fun isDependent(item: SchematicItem): Boolean = when (item) {
        is Line, is Junction, is BusEntry -> hasWidths
        else -> hasVariables(item)
    }

    private companion object {
        fun hasVariables(item: SchematicItem): Boolean = when (item) {
            is Symbol -> item.fields.any { VariableText.hasVariables(it.text) }
            is Label -> VariableText.hasVariables(item.text) ||
                item.fields.any { VariableText.hasVariables(it.text) || it.kind == FieldKind.INTERSHEET_REFERENCES }
            is Note -> VariableText.hasVariables(item.content.text)
            is Sheet -> item.fields.any { VariableText.hasVariables(it.text) }
            is TextBox -> false
            else -> false
        }
    }
}
