package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.format.BoardContents
import dittotrace.board.format.BoardShelves
import dittotrace.board.format.readBoardFiles
import dittotrace.board.format.writeBoardFiles
import dittotrace.netlist.Netlist
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a person changes on the board itself is not taken back, and what both sides change is asked. */
class OwnChangesTest {
    private fun design(value: String = "1k", nets: List<String> = listOf("A", "A", "B", "B"), parts: Int = 4, name: String = "R"): Netlist {
        val byNet = nets.take(parts).indices.groupBy { nets[it] }
        return netlist(
            (1..parts).joinToString("") { component("$name$it", it, if (it == 1) value else "1k") },
            byNet.entries.joinToString("") { (net, at) -> net(net, *at.map { "$name${it + 1}.1" }.toTypedArray()) },
        )
    }

    private val start = board((1..4).joinToString("") { resistor("R$it", "1" to if (it < 3) "A" else "B", symbol = it) })
        .updatedBy(design()).board.saved()

    private fun Board.text(): String {
        val shelves = BoardShelves().updated(mapOf("a" to this))
        return writeBoardFiles(BoardContents(this), "a", shelves).board.decodeToString()
    }

    /** The nets of the four parts, and what their schematic had where that is something else. */
    private fun Board.inShort(): String = text().lines().filter { it.matches(Regex(" +1: .*|.*was:")) }.joinToString("") { it.trim() + " " }

    private fun Board.saved(): Board {
        val shelves = BoardShelves().updated(mapOf("a" to this))
        val bytes = writeBoardFiles(BoardContents(this), "a", shelves).board
        return readBoardFiles(bytes, "a", shelves).board.also { assertEquals(bytes.decodeToString(), it.text()) }
    }

    private fun Board.with(reference: String, change: Footprint.() -> Footprint): Board {
        val handle = handles.getValue(footprint(reference).id)
        return edited { set(handle, (get(handle) as Footprint).change()) }
    }

    private fun Board.withValue(reference: String, value: String) = with(reference) {
        copy(fields = fields.map { if (it.name == FootprintField.VALUE) it.withValue(value) else it })
    }

    private fun Board.withNet(reference: String, net: String): Board {
        val named = copy(nets = nets.edited { named(net) })
        val handle = checkNotNull(named.nets.find(net))
        return named.with(reference) { copy(pads = pads.map { if (it.number == "1") it.copy(net = handle) else it }) }
    }

    private fun Board.without(reference: String): Board = handles.getValue(footprint(reference).id).let { edited { remove(it) } }

    private fun Board.after(netlist: Netlist, vararg answers: Pair<QuestionId, Answer>, chosen: (ChangeId) -> Boolean = { true }) =
        updated(netlist, DEFAULT_LIBRARY, random = Random(1), answers = answers.toMap(), chosen = chosen)

    private fun assertInStep(board: Board, netlist: Netlist) {
        val update = board.after(netlist)
        assertEquals(emptyList(), update.notes.changes())
        assertEquals(emptyList(), update.open)
    }

    @Test
    fun aBoardThatIsInStepSaysNothingMore() {
        assertTrue("version: 1\n" in start.text(), start.text())
        assertInStep(start, design())
    }

    @Test
    fun aValueOfTheBoardStaysUntilTheSchematicHasItsOwn() {
        val changed = start.withValue("R1", "2k").saved()
        assertTrue("version: 2\n" in changed.text() && "was:\n      fields:\n        Value: 1k\n" in changed.text(), changed.text())
        val update = changed.after(design())
        assertEquals("2k", update.board.footprint("R1").value)
        assertEquals(listOf(ChangeId.Kind.VALUE), update.ofBoard.map { it.id.kind })
        assertInStep(update.board.saved(), design())
        // The schematic changes it too.
        val both = update.board.saved().after(design("3k"))
        val question = both.open.single() as Question.BothChanged
        assertEquals(listOf("1k", "3k", "2k"), listOf(question.before, question.schematic, question.board))
        assertEquals("2k", both.board.footprint("R1").value)
        assertEquals(question.id, both.board.saved().after(design("3k")).open.single().id)
        val taken = both.board.after(design("3k"), question.id to Answer.Schematic).board
        assertEquals("3k", taken.footprint("R1").value)
        assertTrue("version: 1\n" in taken.text())
        val kept = both.board.after(design("3k"), question.id to Answer.Board)
        assertEquals(listOf("2k", 1, 0), listOf(kept.board.footprint("R1").value, kept.ofBoard.size, kept.open.size))
        assertInStep(kept.board.saved(), design("3k"))
        // The schematic takes it, and has a say again from then on.
        assertTrue("version: 1\n" in kept.board.matched(design("2k")).text())
        assertEquals("4k", kept.board.matched(design("2k")).saved().after(design("4k")).board.footprint("R1").value)
        // Today's way has the schematic win.
        assertEquals("1k", changed.updatedBy(design(), BoardUpdateOptions(overridesBoard = true)).board.footprint("R1").value)
    }

    @Test
    fun whatIsNotComparedIsNotForgotten() {
        val changed = start.withValue("R1", "2k").withNet("R2", "B").saved()
        val left = changed.updated(design(), DEFAULT_LIBRARY, BoardUpdateOptions(overridesBoard = true)) { false }.board
        assertEquals(changed.text(), left.text())
        assertEquals(changed.text(), changed.matched(design()).text())
    }

    @Test
    fun aPinThatWasPutOnAnotherNetStaysThere() {
        for (net in listOf("B", "MINE")) {
            val changed = start.withNet("R2", net).saved()
            val update = changed.after(design())
            assertEquals(net, update.board.netOf("R2", "1"))
            assertEquals(emptyList(), update.notes.changes())
            assertEquals(listOf("2k".length - 1, 0), listOf(update.ofBoard.size, update.open.size))
            // A net of the schematic that is only called otherwise changes nothing of this.
            val renamed = update.board.saved().after(design(nets = listOf("AA", "AA", "B", "B")))
            assertEquals(listOf("AA", net), listOf("R1", "R2").map { renamed.board.netOf(it, "1") })
            assertEquals(emptyList(), renamed.open)
            assertInStep(renamed.board.saved(), design(nets = listOf("AA", "AA", "B", "B")))
            // The schematic puts it elsewhere.
            val other = design(nets = listOf("A", "C", "B", "B"))
            val question = renamed.board.saved().after(other).open.single()
            assertEquals("C", renamed.board.after(other, question.id to Answer.Schematic).board.netOf("R2", "1"))
            assertEquals(net, renamed.board.after(other, question.id to Answer.Board).board.netOf("R2", "1"))
        }
        // The schematic has followed.
        assertEquals(emptyList(), start.withNet("R2", "B").after(design(nets = listOf("A", "B", "B", "B"))).ofBoard)
    }

    @Test
    fun aPartThatWasTakenOffDoesNotComeBackUnasked() {
        val without = start.without("R4").saved()
        assertTrue("removed here:\n  - symbol: /${id(4)}\n    part: R4\n" in without.text(), without.text())
        val update = without.after(design())
        val question = update.open.single() as Question.TakenOff
        assertEquals("R4", question.reference)
        assertEquals(listOf(3, 0), listOf(update.board.all<Footprint>().size, update.added.size))
        val back = without.after(design(), question.id to Answer.PutBack).board
        assertTrue(back.all<Footprint>().size == 4 && "version: 1\n" in back.text())
        val left = without.after(design(), question.id to Answer.LeaveOut)
        assertEquals(setOf(question.part), left.leavesOut)
        assertTrue("version: 1\n" in left.board.text())
        // The schematic has none of it any more either.
        assertTrue("version: 1\n" in without.after(design(parts = 3)).board.text())
        assertEquals(4, without.updatedBy(design(), BoardUpdateOptions(overridesBoard = true)).board.all<Footprint>().size)
    }

    @Test
    fun aFootprintWithoutItsPartIsAsked() {
        val three = design(parts = 3)
        val update = start.after(three)
        val question = update.open.single() as Question.PartGone
        assertEquals("R4", question.reference)
        assertEquals(4, update.board.all<Footprint>().size)
        assertEquals(3, start.after(three, question.id to Answer.Remove).board.all<Footprint>().size)
        val kept = start.after(three, question.id to Answer.Keep()).board
        assertTrue(Footprint.Attribute.BOARD_ONLY in kept.footprint("R4"))
        assertInStep(kept.saved(), three)
    }

    @Test
    fun aPartWithANewSymbolIsLinkedAgain() {
        fun parts(value: String) = netlist(
            (1..3).joinToString("") { component("R$it", it) } + component("R4", 9, value),
            net("A", "R1.1", "R2.1") + net("B", "R3.1", "R4.1"),
        )
        val same = start.after(parts("1k"))
        assertEquals(emptyList(), same.open)
        assertEquals(start.footprint("R4").id, same.board.footprint("R4").id)
        assertEquals("/${id(9)}", "${same.board.footprint("R4").origin.path}")
        // One of another value is only offered, and is not put beside the old one.
        val other = start.after(parts("5k"))
        val question = other.open.single() as Question.PartGone
        assertEquals(4, other.board.all<Footprint>().size)
        val linked = start.after(parts("5k"), question.id to Answer.IsPart(question.like.single().path)).board
        assertEquals(listOf(start.footprint("R4").id.toString(), "5k"), linked.footprint("R4").let { listOf("${it.id}", it.value) })
        assertInStep(linked.saved(), parts("5k"))
        // The new part gets a footprint of its own, and what becomes of the old one is asked without it from then on.
        val beside = start.after(parts("5k"), question.id to Answer.IsAnother)
        assertEquals(5, beside.board.all<Footprint>().size)
        for (update in listOf(beside, beside.board.saved().after(parts("5k")))) {
            assertEquals(emptyList(), (update.open.single() as Question.PartGone).like)
        }
    }

    @Test
    fun noOneIsTheAuthorOfWhatABoardThatNeverMatchedHasOtherwise() {
        val board = start.withValue("R1", "2k").neverMatched().saved()
        assertTrue("never matched: true\n" in board.text())
        val update = board.after(design())
        assertEquals(listOf(ChangeEffect.NO_AUTHOR), update.notes.changes().map { it.effect })
        assertTrue("version: 1\n" in update.board.text())
        assertTrue("never matched: true\n" in board.after(design()) { false }.board.text())
        assertTrue("version: 1\n" in board.matched(design("2k")).text())
        assertTrue(!board.isAsIn(design()) && board.isAsIn(design("2k")))
    }

    /** Whatever each side does, nothing of the board's own is lost without an answer, and with all answered nothing is left to do. */
    @Test
    fun eachSideKeepsWhatItChanged() = bothSidesChange(start, Random(3))

    @Test
    fun eachSideKeepsWhatItChangedAlsoWhereThereIsCopper() {
        val parts = (1..4).joinToString("") {
            resistor("R$it", "1" to if (it < 3) "A" else "B", symbol = it).replace("(at 100 100)", "(at ${it * 10} 0)")
        }
        fun track(from: Int, to: Int, net: String) =
            """(segment (start $from 0) (end $to 0) (width 0.2) (layer "F.Cu") (net "$net") (uuid "${id(100 + from)}"))"""
        val board = board(parts + track(10, 20, "A") + track(20, 25, "A") + track(30, 40, "B") + track(50, 55, "B"))
        bothSidesChange(board.updatedBy(design()).board.saved(), Random(5))
    }

    private fun bothSidesChange(start: Board, random: Random) {
        val names = listOf("A", "B", "C", "D")
        repeat(500) { round ->
            var board = start
            var design = design()
            repeat(3) { step ->
                val mine = HashMap<String, String>()
                if (random.nextBoolean()) {
                    val part = board.all<Footprint>().random(random).reference
                    val net = (names + "MINE").random(random)
                    if (board.netOf(part, "1") != net) mine[part] = net
                    board = board.withNet(part, net)
                }
                if (random.nextInt(3) == 0) board = board.withValue("R1", "${random.nextInt(3)}k")
                board = board.saved()
                if (random.nextBoolean()) design = design("${random.nextInt(3)}k", List(4) { names.random(random) })
                val answers = HashMap<QuestionId, Answer>()
                var update = board.after(design)
                val text = "$round.$step $mine"
                for ((part, net) in mine) {
                    val isAsked = update.open.any { it is Question.BothChanged && it.reference == part }
                    val now = update.board.netOf(part, "1")
                    val isFollowed = update.ofBoard.any { it.id.of == "${board.footprint(part).id}" }
                    if (net !in names) assertTrue(isAsked || isFollowed || now == net, "$text $now")
                }
                while (update.open.isNotEmpty()) {
                    val open = update.open.filter { it.id !in answers }
                    assertTrue(open.isNotEmpty(), "$text: an answer did nothing, $answers ${update.open}")
                    for (it in open) answers[it.id] = random.answerTo(it, design.nets.map { net -> net.name })
                    update = board.after(design, *answers.toList().toTypedArray())
                }
                val again = update.board.saved().after(design)
                val nets = design.nets.map { net -> net.name to net.nodes.map { it.reference } }
                val all = "$text: ${board.inShort()} by $nets with ${answers.values} " +
                    "is ${update.board.inShort()}, then ${again.board.inShort()}"
                assertEquals(emptyList(), again.notes.changes(), all)
                assertEquals(emptyList(), again.open, all)
                assertEquals(update.ofBoard.map { it.id }.toSet(), again.ofBoard.map { it.id }.toSet(), all)
                assertEquals(update.board.text(), again.board.text(), all)
                board = update.board
            }
        }
    }
}
