package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.sync.BoardUpdateOptions
import dittotrace.board.sync.ChangeId
import dittotrace.board.sync.changes
import dittotrace.geometry.Point
import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import dittotrace.schematic.editing.ChangeItems
import dittotrace.schematic.editing.DeleteItems
import dittotrace.schematic.editing.PasteItems
import dittotrace.schematic.editing.copied
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals

/** Edits of a schematic, and what they come to on its board. */
class WorkedOnSheetsTest {
    private val start = amp().updated()
    private val drawn = checkNotNull(start.loadSchematic())
    private val path = drawn.hierarchy.places.first().file!!

    private fun Schematic.after(command: Command<Schematic>) = assertIs<Outcome.Done<Schematic>>(command.applyTo(this)).design

    private fun Schematic.handle(isWanted: (SchematicItem) -> Boolean): Int = files.getValue(path).items.let { all ->
        all.handles.first { isWanted(all[it]) }
    }

    private fun Schematic.part(name: String) = handle { it is Symbol && it.instances.first().reference == name }

    private fun Schematic.withPart(name: String, to: String): Schematic {
        val handle = part(name)
        val symbol = files.getValue(path).items[handle] as Symbol
        val named = symbol.copy(
            instances = symbol.instances.map { it.copy(reference = to) },
            fields = symbol.fields.map { if (it.kind == FieldKind.REFERENCE) it.withText(to) else it },
        )
        return after(ChangeItems(path, mapOf(handle to named), Uuid.random()))
    }

    private fun Project.with(schematic: Schematic): Pair<Project, List<ChangeId.Kind>> {
        val next = withSchematic(schematic)
        val board = next.head.boards.single()
        val update = next.updated(next.source(), FOOTPRINTS, BoardUpdateOptions(removesUnusedFootprints = true)).getValue(board)
        return next.withBoard(board, update.board) to update.notes.changes().map { it.id.kind }.filter { it != ChangeId.Kind.OTHER }
    }

    private val Project.content: Board get() = readBoard(head.boards.single())

    private fun Project.nets(): Map<Uuid, List<String>> = content.let { board ->
        board.all<Footprint>().associate { part -> part.id to part.pads.map { board.nets.name(it.net) } }
    }

    private fun Schematic.cut(handle: Int, to: String = path, keepsLost: Boolean = true): Schematic {
        val piece = copied(this, handle)
        return after(DeleteItems(path, setOf(handle), Uuid.random()))
            .after(PasteItems(to, piece, Point.ZERO, Uuid.random(), keepsLost = keepsLost))
    }

    private fun copied(schematic: Schematic, handle: Int) = schematic.copied(schematic.hierarchy.places.first(), setOf(handle))

    @Test
    fun aSecondUpdateChangesNothing() {
        assertEquals(
            emptyList(),
            start.updated(start.source(), FOOTPRINTS).values.single().notes.mapNotNull {
                it.change?.let { _ -> it.text }
            },
        )
    }

    @Test
    fun aPartThatIsCutAndPastedIsStillItself() {
        val (after, changes) = start.with(drawn.cut(drawn.part("R3")))
        assertEquals(emptyList(), changes)
        assertEquals(start.nets(), after.nets())
        // One with a new symbol is known by its name, value and footprint.
        val (linked, asNew) = start.with(drawn.cut(drawn.part("R3"), keepsLost = false))
        assertEquals(emptyList(), asNew)
        assertEquals(start.nets(), linked.nets())
    }

    @Test
    fun aCopyBesideTheOriginalIsAnother() {
        val piece = copied(drawn, drawn.part("R3"))
        val pasted = drawn.after(PasteItems(path, piece, Point(2_540_000, 0), Uuid.random(), keepsLost = true))
        val ids = pasted.files.getValue(path).items.items.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
        assertEquals(listOf(ChangeId.Kind.ADD_PART), start.with(pasted).second)
    }

    /** While two parts have one name by mistake, each keeps its own pins. */
    @Test
    fun partsThatShareANameKeepTheirNets() {
        val (twice, changes) = start.with(drawn.withPart("R3", "R1"))
        assertEquals(listOf(ChangeId.Kind.REFERENCE), changes)
        assertEquals(listOf("R1", "R1", "R2", "R2"), twice.content.all<Footprint>().map { it.reference }.sorted().toList())
        assertEquals(start.nets(), twice.nets())
        val (back, _) = twice.with(drawn)
        assertEquals(start.nets(), back.nets())
        assertEquals(listOf("R1", "R2", "R2", "R3"), back.content.all<Footprint>().map { it.reference }.sorted().toList())
    }

    @Test
    fun aSheetThatIsCutAndPastedKeepsItsParts() {
        val inside = "inside.kicad_sch"
        val box = """(sheet (at 10 10) (size 20 20) (uuid "${id(800)}") (property "Sheetname" "In" (at 0 0 0))
            (property "Sheetfile" "$inside" (at 0 0 0)) (instances (project "amp" (path "/${id(900)}" (page "2")))))"""
        val parts = resistor(5, "R5", 100, sheet = "/${id(900)}/${id(800)}")
        val files = directory(
            "amp.kicad_pro" to SETTINGS,
            "amp.kicad_sch" to sheet(900, box),
            inside to sheet(901, parts),
            "amp.kicad_pcb" to EMPTY_BOARD,
        )
        val project = importKicadProject(files, "amp.kicad_pro").project.updated()
        val schematic = checkNotNull(project.loadSchematic())
        val pasted = schematic.cut(schematic.handle { it is Sheet })
        val (after, changes) = project.with(pasted)
        assertEquals(emptyList(), changes)
        assertEquals(project.nets(), after.nets())
        val symbols = pasted.files.values.flatMap { it.items.items }.filterIsInstance<Symbol>()
        assertEquals(1, symbols.single().instances.size)
        assertNotEquals(0, project.nets().size)
    }

    @Test
    fun aPartOfASheetThatIsShownTwiceKeepsBothNames() {
        val inside = "inside.kicad_sch"
        fun box(number: Int) = """(sheet (at $number 10) (size 20 20) (uuid "${id(number)}") (property "Sheetname" "In$number" (at 0 0 0))
            (property "Sheetfile" "$inside" (at 0 0 0)) (instances (project "amp" (path "/${id(900)}" (page "$number")))))"""
        val first = "/${id(900)}/${id(800)}"
        val part = resistor(5, "R5", 100, sheet = first)
            .replace("(path ", """(path "/${id(900)}/${id(850)}" (reference "R6") (unit 1)) (path """)
        val files = directory(
            "amp.kicad_pro" to SETTINGS,
            "amp.kicad_sch" to sheet(900, box(800) + box(850)),
            inside to sheet(901, part),
            "amp.kicad_pcb" to EMPTY_BOARD,
        )
        val project = importKicadProject(files, "amp.kicad_pro").project.updated()
        val schematic = checkNotNull(project.loadSchematic())
        val places = schematic.hierarchy.places.filter { it.sheet != null }
        assertEquals(listOf("R5", "R6"), project.content.all<Footprint>().map { it.reference }.sorted().toList())
        for (place in places) {
            val file = checkNotNull(place.file)
            val handle = schematic.files.getValue(file).items.handles.first()
            val piece = schematic.copied(place, setOf(handle))
            val pasted = schematic.after(DeleteItems(file, setOf(handle), Uuid.random()))
                .after(PasteItems(file, piece, Point.ZERO, Uuid.random(), keepsLost = true))
            assertEquals(emptyList(), project.with(pasted).second)
        }
    }
}
