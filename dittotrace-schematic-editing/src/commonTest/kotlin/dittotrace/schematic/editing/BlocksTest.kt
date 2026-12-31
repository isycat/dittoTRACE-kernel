package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Command
import dittotrace.model.LibraryId
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Group
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolOrientation
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BlocksTest {
    private val path = "qa/data/eeschema/issue12814_1.kicad_sch"
    private val design by lazy { kicadSchematic("issue12814_1") }
    private val block by lazy { design.asFragment() }
    private val random = Random(5)
    private val source = LibraryId("Blocks", "Gates")

    private fun id() = Uuid.random(random)

    private fun Schematic.after(command: Command<Schematic>): Schematic = when (val outcome = command.applyTo(this)) {
        is Outcome.Done -> outcome.design
        is Outcome.Refused -> error(outcome.reason)
    }

    private fun Schematic.group(): Int {
        var found = -1
        files.getValue(path).items.forEach { handle, item -> if (item is Group && item.source == source) found = handle }
        return found
    }

    private fun Schematic.members(): List<Symbol> {
        val items = files.getValue(path).items
        val members = (items[group()] as Group).members
        return items.items.filterIsInstance<Symbol>().filter { it.id in members }
    }

    private fun Schematic.changes(block: Fragment): BlockChanges = assertNotNull(blockChanges(path, group(), block))

    private val placed by lazy { design.after(PasteItems(path, block.grouped(source, id()), Point(5_080_000, 0), id())) }

    private fun Fragment.mapSymbols(change: (Symbol) -> Symbol?) = copy(items = items.mapNotNull { if (it is Symbol) change(it) else it })

    @Test
    fun aPlacedBlockIsInStepAlsoWhereItWasMovedAndTurned() {
        assertTrue(placed.changes(block).isInStep)
        val moved = placed.after(MoveItems(path, setOf(placed.group()), Point(2_540_000, 5_080_000), id()))
        assertTrue(moved.changes(block).isInStep)
        val turned = placed.after(TurnItems(path, setOf(placed.group()), SymbolOrientation.TURN_90, Point.ZERO, id()))
        val changes = turned.changes(block)
        assertTrue(changes.gone.isEmpty() && changes.new.isEmpty(), "${changes.gone.size} gone, ${changes.new.size} new")
    }

    @Test
    fun aNewValueInTheLibraryComesWithoutLosingNumbers() {
        val changed = block.mapSymbols { symbol ->
            symbol.copy(fields = symbol.fields.map { if (it.kind == FieldKind.VALUE) it.withText(it.text + "-X") else it })
        }
        val count = block.items.count { it is Symbol }
        assertEquals(count, placed.changes(changed).changed.size)
        val updated = placed.after(UpdateBlock(path, placed.group(), changed, id()))
        assertTrue(updated.changes(changed).isInStep)
        assertTrue(updated.members().all { it.field(FieldKind.VALUE)?.text.orEmpty().endsWith("-X") })
        val before = placed.members().associate { it.id to it.instances }
        assertEquals(before, updated.members().associate { it.id to it.instances })
    }

    @Test
    fun partsThatCameAndWentInTheLibraryDoSoHere() {
        val first = block.items.filterIsInstance<Symbol>().first()
        val less = block.mapSymbols { symbol -> symbol.takeIf { it.id != first.id } }
        assertEquals(1, placed.changes(less).gone.size)
        val without = placed.after(UpdateBlock(path, placed.group(), less, id()))
        assertEquals(placed.members().size - 1, without.members().size)
        assertEquals(1, without.changes(block).new.size)
        val again = without.after(UpdateBlock(path, without.group(), block, id()))
        assertTrue(again.changes(block).isInStep)
        assertEquals(placed.members().size, again.members().size)
        assertEquals(source, assertIs<Group>(again.files.getValue(path).items[again.group()]).source)
    }

    @Test
    fun theRestOfTheSheetStays() {
        val updated = placed.after(UpdateBlock(path, placed.group(), block, id()))
        val old = design.files.getValue(path).items.items.map { it.id }.toSet()
        assertEquals(old, updated.files.getValue(path).items.items.map { it.id }.filter { it in old }.toSet())
    }
}
