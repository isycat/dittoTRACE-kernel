package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.rules.BoardCheck
import dittotrace.board.sync.BoardScope
import dittotrace.board.sync.BoardUpdateOptions
import dittotrace.board.sync.SchematicUpdateOptions
import dittotrace.board.sync.updatedFrom
import dittotrace.files.Json
import dittotrace.files.format
import dittotrace.model.UuidPath
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectBoardsTest {
    private val r1 = UuidPath.parse("/${id(1)}")
    private val small = BoardScope("Small", setOf(r1))

    private fun Project.board(name: String): ProjectBoard = head.boards.single { it.name == name }

    private fun Project.content(name: String): Board = checkNotNull(readBoard(board(name)))

    private fun Board.parts() = all<Footprint>().associate { it.reference to "${it.source.name} ${it.value}" }

    private fun Project.states() = compared(source(), StillWorld).associate { it.board.name to it.differences?.size }

    private fun Project.width(board: String, netClass: String): String? = boardSettings(board(board)).list("net_settings.classes")
        .filterIsInstance<Json.Object>().find { it.text("name") == netClass }?.let { (it["track_width"] as? Json.Number)?.text }

    private fun Json.Object.withClass(text: String) =
        with("net_settings.classes", Json.Array(list("net_settings.classes") + Json.parse(text)))

    @Test
    fun boardsOfOneSchematicEachHaveWhatTheyAreFor() {
        val project = amp().withNewBoard("Pocket", scope = small)
        assertEquals(mapOf<String, Int?>("amp" to 3, "Pocket" to 2), project.states())
        val updated = project.updated()
        assertEquals(mapOf("R1" to "R_0603 1k", "R2" to "R_0603 1k", "R3" to "R_0603 1k"), updated.content("amp").parts())
        assertEquals(mapOf("R2" to "R_0402 2k", "R3" to "R_0603 1k"), updated.content("Pocket").parts())
        assertEquals(mapOf<String, Int?>("amp" to 0, "Pocket" to 0), updated.states())
        val nets = updated.content("Pocket").let { board -> board.all<Footprint>().flatMap { it.pads }.map { board.nets.name(it.net) } }
        assertEquals(setOf("MID", "OUT", "GND"), nets.toSet())
    }

    @Test
    fun aBoardForAllVariantsHasFootprintsForThoseWithoutABoard() {
        val alone = amp().updated()
        val both = alone.content("amp").all<Footprint>().filter { it.reference == "R2" }
        assertEquals(setOf("R_0402", "R_0603"), both.map { it.source.name }.toSet())
        assertEquals(setOf("Small"), alone.content("amp").variants.keys)
        val project = alone.withNewBoard("Pocket", scope = small)
        val options = BoardUpdateOptions(removesUnusedFootprints = true)
        val update = project.updated(project.source(), FOOTPRINTS, options).getValue(project.board("amp"))
        assertEquals(listOf("R1", "R2", "R3"), update.board.all<Footprint>().map { it.reference }.sorted())
        assertEquals(emptySet(), update.board.variants.keys)
    }

    @Test
    fun aChangeFromOneBoardIsMissedOnTheOthers() {
        val project = amp().withNewBoard("Pocket", scope = small).withNewBoard("Made").updated()
        val locked = project.withChanged(project.board("Made").copy(isLocked = true))
        val pocket = locked.content("Pocket")
        val renumbered = pocket.edited {
            pocket.items.forEach { handle, item ->
                if (item is Footprint && item.reference == "R3") {
                    set(handle, item.copy(fields = item.fields.map { if (it.name == "Reference") it.withValue("R7") else it }))
                }
            }
        }
        val before = locked.source()
        val update = before.updatedFrom(renumbered, SchematicUpdateOptions(scope = small))
        assertEquals(listOf("Changed reference R3 to R7."), update.notes.map { it.text })
        val saved = locked.withBoard(locked.board("Pocket"), renumbered).withSchematic(update.schematic, before.symbols.schematic)
        val states = saved.compared(saved.source(), StillWorld)
        assertEquals(mapOf("amp" to true, "Pocket" to false, "Made" to false), states.associate { it.board.name to it.isBehind })
        assertNull(states.last().differences)
        assertTrue(states[0].differences.orEmpty().any { it.check == BoardCheck.MISSING_FOOTPRINT })
        assertEquals(setOf("amp", "Pocket"), saved.updated(saved.source(), FOOTPRINTS).keys.map { it.name }.toSet())
    }

    @Test
    fun whatIsOtherOnTheBoardOfAVariantIsToldToTheVariant() {
        val project = amp().withNewBoard("Pocket", scope = small).updated()
        val pocket = project.content("Pocket")
        val changed = pocket.edited {
            pocket.items.forEach { handle, item ->
                if (item is Footprint) {
                    val value = if (item.reference == "R2") "1k" else "3k"
                    val fields = item.fields.map { if (it.name == "Value") it.withValue(value) else it }
                    set(handle, item.copy(fields = fields, attributes = item.attributes + Footprint.Attribute.NOT_IN_BOM))
                }
            }
        }
        val source = project.source()
        val schematic = source.updatedFrom(changed, SchematicUpdateOptions(scope = small)).schematic
        val saved = project.withSchematic(schematic, source.symbols.schematic).withBoard(project.board("Pocket"), changed)
        assertEquals(mapOf<String, Int?>("amp" to 0, "Pocket" to 0), saved.updated().states())
        val parts = saved.updated()
        assertEquals("R_0603 1k", parts.content("amp").parts()["R3"])
        assertEquals("R_0603 3k", parts.content("Pocket").parts()["R3"])
        assertEquals("R_0402 1k", parts.content("Pocket").parts()["R2"])
    }

    @Test
    fun aBoardHasRulesOfItsOwnAndSharesTheCircuit() {
        val project = amp().withNewBoard("Pocket").let { it.withFile("pocket.kicad_dru", "(version 1)".encodeToByteArray()) }
        val pocket = project.board("Pocket")
        val own = project.boardSettings(pocket).with("board.design_settings.rules.min_clearance", Json.Number("0.1"))
            .with("net_settings.netclass_patterns", Json.parse("""[{"netclass": "Fast", "pattern": "IN"}]"""))
            .withClass("""{"name": "Fast", "track_width": 0.15}""")
        val changed = project.withBoardSettings(pocket, own)
        assertEquals("0.2", (changed.settings()["board.design_settings.rules.min_clearance"] as Json.Number).text)
        assertEquals("0.1", (changed.boardSettings(pocket)["board.design_settings.rules.min_clearance"] as Json.Number).text)
        assertEquals("0.15", changed.width("amp", "Fast"))

        // Another width on the first board leaves this one alone, and what is new there is here as well.
        val fast = """{"name": "Fast", "track_width": 0.3}"""
        val classes = """[{"name": "Default"}, {"name": "Power"}, $fast, {"name": "Slow", "track_width": 2.0}]"""
        val wider = changed.withSettings(
            changed.settings().with("net_settings.classes", Json.parse(classes)).with("text_variables.REV", Json.Text("B")),
        )
        assertEquals(listOf("0.15", "2.0"), listOf(wider.width("Pocket", "Fast"), wider.width("Pocket", "Slow")))
        val saved = checkNotNull(settingsIn(wider.files.getValue("pocket.kicad_pro")))
        assertEquals("B", saved.text("text_variables.REV"))
        assertEquals("pocket.kicad_pro", saved.text("meta.filename"))
        assertEquals(100_000, assertNotNull(wider.openBoard(pocket, StillWorld)).rules.settings.least.clearance)
    }

    @Test
    fun settingsThatKicadChangedOnOneBoardAreToldOf() {
        val project = amp().withNewBoard("Pocket")
        assertEquals(emptyList(), project.head.boards.flatMap(project::strayingSettings))
        val changed = project.boardSettings(project.board("Pocket")).with("text_variables.REV", Json.Text("C"))
        val strayed = project.withFile("pocket.kicad_pro", changed.format().encodeToByteArray())
        assertEquals(listOf("text_variables"), strayed.strayingSettings(strayed.board("Pocket")))
        assertEquals("A", strayed.boardSettings(strayed.board("Pocket")).text("text_variables.REV"))
    }

    private val laidOut = EMPTY_BOARD.dropLast(1) + """
        (net 0 "") (net 1 "GND")
        (footprint "T:R" (layer "F.Cu") (uuid "${id(50)}") (at 10 10) (pad "1" smd rect (at 0 0) (size 1 1) (layers "F.Cu") (net 1 "GND")))
        (segment (start 0 0) (end 5 0) (width 0.2) (layer "F.Cu") (net 1) (uuid "${id(51)}"))
        (gr_line (start 0 0) (end 9 0) (stroke (width 0.1) (type solid)) (layer "Edge.Cuts") (uuid "${id(52)}"))
        (group "both" (uuid "${id(53)}") (members "${id(50)}" "${id(51)}"))
        (group "copper" (uuid "${id(54)}") (members "${id(51)}"))
        (group "outer" (uuid "${id(55)}") (members "${id(54)}")))
    """.trimIndent()

    @Test
    fun aCopyStartsWithWhatIsChosen() {
        val bare = amp().withFile("amp.kicad_dru", "(version 1)".encodeToByteArray())
        val project = bare.withFile("amp.kicad_pcb", laidOut.encodeToByteArray())
        val main = project.board("amp")
        val whole = project.withCopy(main, "Pocket")
        assertContentEquals(project.files["amp.kicad_pcb"], whole.files["pocket.kicad_pcb"])
        assertContentEquals(project.files["amp.kicad_dru"], whole.files["pocket.kicad_dru"])

        fun ids(copy: BoardCopy): List<String> {
            val board = project.withCopy(main, "Pocket", copy).content("Pocket")
            return board.handles.keys.map { it.toString().takeLast(2) }.sorted()
        }
        assertEquals(listOf("50", "52", "53"), ids(BoardCopy(copper = false)))
        assertEquals(listOf("51", "52", "54", "55"), ids(BoardCopy(parts = false)))
        assertEquals(listOf("52"), ids(BoardCopy(parts = false, copper = false)))
        assertEquals(emptyList(), ids(BoardCopy(parts = false, copper = false, drawings = false, rules = false)))
        assertFailsWith<ProjectError> { ids(BoardCopy(rules = false)) }
    }

    @Test
    fun boardsAreNamedOrderedAndTakenAway() {
        val project = amp().withNewBoard("Größe 2").withNewBoard("Pocket").withNewBoard("pocket!")
        assertEquals(
            listOf("amp.kicad_pcb", "gr-e-2.kicad_pcb", "pocket.kicad_pcb", "pocket-2.kicad_pcb"),
            project.head.boards.map { it.file },
        )
        assertFailsWith<ProjectError> { project.withNewBoard("POCKET") }
        assertFailsWith<ProjectError> { project.withChanged(project.board("Pocket").copy(name = "amp")) }
        val renamed = project.withChanged(project.board("Pocket").copy(name = "Tiny"))
        assertEquals("pocket.kicad_pcb", renamed.board("Tiny").file)
        assertEquals(listOf("Tiny", "amp", "Größe 2", "pocket!"), renamed.withMoved(renamed.board("Tiny"), 0).head.boards.map { it.name })
        val less = renamed.withoutBoard(renamed.board("Tiny")).withoutBoard(renamed.board("amp"))
        assertFalse(listOf("pocket.kicad_pcb", "pocket.kicad_pro", "amp.kicad_pcb").any(less.files::contains))
        assertTrue("amp.kicad_pro" in less.files)
        val scoped = project.withChanged(project.board("Pocket").copy(scope = small)).withVariantRenamed("Small", "Tiny")
        assertEquals("Tiny", scoped.board("Pocket").scope.variant)
    }

    @Test
    fun aBoardGetsWhatChangedWhileItWasLocked() {
        val project = amp().withNewBoard("Pocket")
        val locked = project.withChanged(project.board("Pocket").copy(isLocked = true))
        val changed = locked.withSettings(locked.settings().with("text_variables.REV", Json.Text("B")))
        assertContentEquals(project.files["pocket.kicad_pro"], changed.files["pocket.kicad_pro"])
        assertEquals("A", changed.boardSettings(changed.board("Pocket")).text("text_variables.REV"))
        val freed = changed.withChanged(changed.board("Pocket").copy(isLocked = false))
        assertEquals("B", settingsIn(freed.files.getValue("pocket.kicad_pro"))?.text("text_variables.REV"))
    }
}
