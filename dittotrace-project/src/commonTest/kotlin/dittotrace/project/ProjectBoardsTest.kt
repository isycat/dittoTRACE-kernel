package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.files.readBoard
import dittotrace.board.rules.BoardCheck
import dittotrace.board.sync.Answer
import dittotrace.board.sync.BoardScope
import dittotrace.board.sync.BoardUpdateOptions
import dittotrace.board.sync.SchematicUpdateOptions
import dittotrace.board.sync.boardNetlist
import dittotrace.board.sync.updatedFrom
import dittotrace.board.sync.withNetEntriesKeptFrom
import dittotrace.files.Json
import dittotrace.model.UuidPath
import dittotrace.nets.NetPattern
import dittotrace.schematic.Label
import dittotrace.schematic.Schematic
import dittotrace.schematic.mapItems
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectBoardsTest {
    private val r1 = UuidPath.parse("/${id(1)}")
    private val small = BoardScope("Small", setOf(r1))

    private fun Project.board(name: String): ProjectBoard = head.boards.single { it.name == name }

    private fun Project.content(name: String): Board = readBoard(board(name))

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
        val saved = locked.withBoard(locked.board("Pocket"), renumbered).withSchematic(update.schematic)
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
        val saved = project.withSchematic(schematic).withBoard(project.board("Pocket"), changed)
        assertEquals(mapOf<String, Int?>("amp" to 0, "Pocket" to 0), saved.updated().states())
        val parts = saved.updated()
        assertEquals("R_0603 1k", parts.content("amp").parts()["R3"])
        assertEquals("R_0603 3k", parts.content("Pocket").parts()["R3"])
        assertEquals("R_0402 1k", parts.content("Pocket").parts()["R2"])
    }

    @Test
    fun aBoardHasRulesOfItsOwnAndSharesTheCircuit() {
        val project = amp().withNewBoard("Pocket")
        val pocket = project.board("Pocket")
        val own = project.boardSettings(pocket).with("board.design_settings.rules.min_clearance", Json.Number("0.1"))
            .with("net_settings.netclass_patterns", Json.parse("""[{"netclass": "Fast", "pattern": "IN"}]"""))
            .withClass("""{"name": "Fast", "track_width": 0.15}""")
        val changed = project.withBoardSettings(pocket, own, rules = "(version 1)\n(rule a (constraint clearance (min 1mm)))")
        assertEquals("0.2", (changed.boardSettings(changed.board("amp"))["board.design_settings.rules.min_clearance"] as Json.Number).text)
        assertEquals("0.1", (changed.boardSettings(pocket)["board.design_settings.rules.min_clearance"] as Json.Number).text)
        assertEquals(
            "Fast",
            (changed.boardSettings(changed.board("amp")).list("net_settings.netclass_patterns").single() as Json.Object).text("netclass"),
        )
        assertEquals("0.15", changed.width("Pocket", "Fast"))
        assertTrue(
            changed.boardSettings(changed.board("amp")).list("net_settings.classes").any {
                (it as Json.Object).text("name") == "Fast"
            },
        )

        // Another width on the first board leaves this one alone, and what is shared is there on both.
        val amp = changed.board("amp")
        val wider = changed.withBoardSettings(
            amp,
            changed.boardSettings(amp).with("text_variables.REV", Json.Text("B"))
                .with(
                    "net_settings.classes",
                    Json.parse("""[{"name": "Default"}, {"name": "Power"}, {"name": "Fast", "track_width": 0.3}]"""),
                ),
        )
        assertEquals(listOf<String?>("0.15", "0.3"), listOf(wider.width("Pocket", "Fast"), wider.width("amp", "Fast")))
        assertEquals("B", wider.boardSettings(pocket).text("text_variables.REV"))
        val rules = wider.openBoard(pocket, StillWorld).rules
        assertEquals(100_000, rules.settings.least.clearance)
        assertTrue("(rule a" in wider.boardRules(pocket).orEmpty() || "(rule \"a\"" in wider.boardRules(pocket).orEmpty())
        assertSameFiles(wider.toDirectory(), Project.read(wider.toFile()).toDirectory())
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
    fun whatAPersonLeavesOutOfABoardStaysOut() {
        val whole = amp().updated()
        val board = whole.head.boards.single()
        val content = whole.readBoard(board)
        val gone = content.handles.getValue(content.all<Footprint>().first { it.reference == "R3" }.id)
        val less = whole.withBoard(board, content.edited { remove(gone) })
        val asked = less.updated(less.source(), FOOTPRINTS).getValue(board).open.single()
        val answers = mapOf(board to mapOf(asked.id to Answer.LeaveOut))
        val left = less.withUpdates(less.updated(less.source(), FOOTPRINTS, answers = answers))
        assertEquals(1, left.head.boards.single().scope.leftOut.size)
        val again = left.updated(left.source(), FOOTPRINTS).values.single()
        assertEquals(listOf(0, 0, 3), listOf(again.open.size, again.ofBoard.size, again.board.all<Footprint>().size))
    }

    @Test
    fun whatIsSaidOfANetGoesAlongWithItsName() {
        val start = amp().updated()
        val plain = checkNotNull(start.loadSchematic())
        val classes = plain.settings.netClasses.withPattern("OUT", "Power")
        val whole = start.withSchematic(plain.withSettings(plain.settings.copy(netClasses = classes)))
        val drawn = checkNotNull(whole.loadSchematic())
        fun Schematic.withLabels(names: Map<String, String>) = withFiles(
            files.mapValues { (_, sheet) ->
                sheet.mapItems { item ->
                    if (item is Label &&
                        item.text in names
                    ) {
                        item.copy(content = item.content.copy(text = names.getValue(item.text)))
                    } else {
                        item
                    }
                }
            },
        )
        fun Schematic.powered() = settings.netClasses.patterns.filter { it.className == "Power" }.map { it.pattern }.toSet()
        assertEquals(setOf("GND", "OUT"), drawn.powered())
        // Where a sheet is edited, and where only the update of a board can tell.
        val renamed = drawn.withLabels(mapOf("OUT" to "AUX"))
        assertEquals(setOf("GND", "AUX"), renamed.withNetEntriesKeptFrom(drawn) { source(it).boardNetlist() }.powered())
        // The names of most nets have something in them that a pattern gives a meaning to.
        fun moved(from: String, pattern: String, to: String): Set<String> {
            val classes = drawn.settings.netClasses.copy(patterns = listOf(NetPattern(pattern, "Power")))
            val before = drawn.withLabels(mapOf("OUT" to from)).run { withSettings(settings.copy(netClasses = classes)) }
            return before.withLabels(mapOf(from to to)).withNetEntriesKeptFrom(before) { source(it).boardNetlist() }.powered()
        }
        assertEquals(setOf("QSPI{slash}SD(0)"), moved("SPI/SD0", "SPI{slash}SD0", "QSPI/SD(0)"))
        assertEquals(setOf("""Q\*1"""), moved("Q", "Q", "Q*1"))
        assertEquals(setOf("Q1"), moved("Q*1", """Q\*1""", "Q1"))
        assertEquals(setOf("SPI*"), moved("SPI/SD0", "SPI*", "QSPI"))
        val project = whole.withSchematic(renamed)
        val updates = project.updated(project.source(), FOOTPRINTS)
        assertEquals(setOf("GND", "AUX"), checkNotNull(project.withUpdates(updates).loadSchematic()).powered())
        // Two that swap names.
        val swapped = whole.withSchematic(drawn.withLabels(mapOf("OUT" to "MID", "MID" to "OUT")))
        val both = swapped.updated(swapped.source(), FOOTPRINTS)
        val entry = swapped.entriesOfReusedNames(both).single()
        assertEquals(listOf("OUT", "MID", listOf("Power")), listOf(entry.net, entry.now, entry.classes))
        assertEquals(setOf("GND", "OUT"), checkNotNull(swapped.withUpdates(both).loadSchematic()).powered())
        assertEquals(setOf("GND", "MID"), checkNotNull(swapped.withUpdates(both, setOf("OUT")).loadSchematic()).powered())
    }

    @Test
    fun aBoardThatIsNotAsItsSchematicSaysIsMarkedOnce() {
        val whole = amp().updated()
        assertEquals(whole.head to true, whole.withUnmatchedMarked(whole.source()).let { it.head to (it === whole) })
        val marked = amp().let { it.withUnmatchedMarked(it.source()) }
        assertEquals(false, marked.readBoard(marked.head.boards.single()).taken.isKnown)
        val matched = marked.updated()
        assertEquals(true, matched.readBoard(matched.head.boards.single()).taken.isKnown)
    }

    @Test
    fun aCopyStartsWithWhatIsChosen() {
        val bare = amp()
        val project = bare.withBoard(bare.board("amp"), readBoard(laidOut.encodeToByteArray()).value)
        val main = project.board("amp")
        val whole = project.withCopy(main, "Pocket")
        assertContentEquals(project.files["boards/amp.dittotrace"], whole.files["boards/pocket.dittotrace"])
        assertEquals(1, whole.files.keys.count { it.startsWith("parts/footprints/") })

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
            listOf("amp", "gr-e-2", "pocket", "pocket-2").map { "boards/$it.dittotrace" },
            project.head.boards.map { it.file },
        )
        assertFailsWith<ProjectError> { project.withNewBoard("POCKET") }
        assertFailsWith<ProjectError> { project.withChanged(project.board("Pocket").copy(name = "amp")) }
        val renamed = project.withChanged(project.board("Pocket").copy(name = "Tiny"))
        assertEquals("boards/pocket.dittotrace", renamed.board("Tiny").file)
        assertEquals(listOf("Tiny", "amp", "Größe 2", "pocket!"), renamed.withMoved(renamed.board("Tiny"), 0).head.boards.map { it.name })
        val less = renamed.withoutBoard(renamed.board("Tiny")).withoutBoard(renamed.board("amp"))
        assertFalse(listOf("boards/pocket.dittotrace", ".cache/pocket.copper", "boards/amp.dittotrace").any(less.files::contains))
        val scoped = project.withChanged(project.board("Pocket").copy(scope = small)).withVariantRenamed("Small", "Tiny")
        assertEquals("Tiny", scoped.board("Pocket").scope.variant)
    }

    @Test
    fun aLockedBoardStaysAsItWasMade() {
        val project = amp().withNewBoard("Made").updated()
        val locked = project.withChanged(project.board("Made").copy(isLocked = true))
        val made = locked.board("Made")
        assertTrue(made.fillFile in locked.files && made.cacheFile !in locked.files)
        assertFailsWith<ProjectError> { locked.withBoard(made, Board()) }
        assertFailsWith<ProjectError> { locked.withBoardSettings(made, locked.boardSettings(made)) }

        // The pads of all resistors on the other board get wider, which it shared the footprint file of until now.
        val amp = locked.content("amp")
        val wider = amp.edited {
            amp.items.forEach { handle, item ->
                if (item is Footprint) set(handle, item.copy(description = "wider"))
            }
        }
        val changed = locked.withSettings(locked.head.settings.with("text_variables.REV", Json.Text("B")))
            .withBoard(locked.board("amp"), wider)
        for (path in listOf(made.file, made.fillFile)) assertContentEquals(locked.files[path], changed.files[path])
        val reopened = Project.read(changed.toFile())
        assertEquals(listOf(""), reopened.content("Made").all<Footprint>().map { it.description }.distinct())
        assertTrue(reopened.hasCopper(made))
        assertEquals(4, reopened.files.keys.count { it.startsWith("parts/footprints/") })
        assertEquals("A", reopened.boardSettings(made).text("text_variables.REV"))
        assertEquals("B", reopened.boardSettings(reopened.board("amp")).text("text_variables.REV"))
        assertEquals(listOf("text_variables.REV"), reopened.changedSince(made))

        // Freed, it has what changed meanwhile, and its copper has to be worked out anew.
        val freed = reopened.withChanged(made.copy(isLocked = false))
        assertEquals("B", freed.boardSettings(freed.board("Made")).text("text_variables.REV"))
        assertFalse(freed.hasCopper(freed.board("Made")))
        assertFalse(made.fillFile in freed.files)
    }

    @Test
    fun aPartThatChangesOnAllBoardsKeepsItsFile() {
        val project = amp().withNewBoard("Pocket").updated()
        val before = project.files.keys.filter { it.startsWith("parts/footprints/") }
        fun changed(name: String, text: String) = project.content(name).let { board ->
            board.edited { board.items.forEach { handle, item -> if (item is Footprint) set(handle, item.copy(description = text)) } }
        }
        val both = project.withBoards(listOf("amp", "Pocket").associate { project.board(it) to changed(it, "wider") })
        assertEquals(before, both.files.keys.filter { it.startsWith("parts/footprints/") })
        val one = project.withBoard(project.board("Pocket"), changed("Pocket", "wider"))
        assertEquals(before.size * 2, one.files.keys.count { it.startsWith("parts/footprints/") })
        assertContentEquals(project.files[before.first()], one.files[before.first()])
    }

    @Test
    fun copperThatIsNotUpToDateIsNotKept() {
        val project = amp()
        val board = project.board("amp")
        assertTrue(project.hasCopper(board) && Project.read(project.toFile()).hasCopper(board))
        val unfilled = project.withBoard(board, project.readBoard(board), filled = false)
        assertFalse(unfilled.hasCopper(board) || board.cacheFile in unfilled.files)
        val cloned = openProject(MemoryDirectory(project.toDirectory().filterKeys { !it.startsWith(".cache/") })).project
        assertFalse(cloned.hasCopper(board))
        val other = project.withSettings(project.head.settings.with("text_variables.REV", Json.Text("B")))
        assertFalse(other.hasCopper(board))
        val severe = project.boardSettings(board).with("board.design_settings.rule_severities.clearance", Json.Text("warning"))
        assertTrue(project.withBoardSettings(board, severe).let { Project.read(it.toFile()) }.hasCopper(board))
    }

    @Test
    fun kicadHasAProjectForEachBoardAndIsToldWhatItLoses() {
        val project = amp().let { it.withCopy(it.head.boards.first(), "Slim") }.run {
            withChanged(head.boards.last().copy(isLocked = true))
        }
        val exported = project.toKicad()
        assertEquals(project.head.boards, exported.projects.map { it.board })
        assertEquals("amp.kicad_pro", exported.projects.first().path)
        assertTrue(exported.projects.last().path.let { '/' in it && it in exported.files })
        val slim = project.head.boards.last().file
        assertEquals(
            listOf(Loss.OWN_PROJECT, Loss.LOCK),
            exported.notCarried.filter {
                it.where == slim && it.loss != Loss.OTHER
            }.map { it.loss },
        )
        assertEquals(listOf(null), Project.empty("Bare").toKicad().projects.map { it.board })
    }
}
