package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.editing.FootprintExchange
import dittotrace.board.format.BoardContents
import dittotrace.board.format.BoardShelves
import dittotrace.board.format.readBoardFiles
import dittotrace.board.format.writeBoardFiles
import dittotrace.netlist.Netlist
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a person is asked about the copper of a board, and what the answers do. */
class QuestionsTest {
    private fun part(n: Int, net: String) = resistor("R$n", "1" to net, symbol = n).replace("(at 100 100)", "(at ${n * 10} 0)")

    private fun track(from: Double, to: Double, net: String, id: Int) =
        """(segment (start $from 0) (end $to 0) (width 0.2) (layer "F.Cu") (net "$net") (uuid "${id(id)}"))"""

    private fun via(at: Double, net: String, id: Int) =
        """(via (at $at 5) (size 0.6) (drill 0.3) (layers "F.Cu" "B.Cu") (net "$net") (uuid "${id(id)}"))"""

    private fun area(from: Int, to: Int, net: String, id: Int): String {
        val points = "(xy $from -3) (xy $to -3) (xy $to 3) (xy $from 3)"
        return """(zone (net "$net") (layer "F.Cu") (uuid "${id(id)}") (connect_pads yes (clearance 0.1)) (min_thickness 0.1) (fill yes)
            (polygon (pts $points)) (filled_polygon (layer "F.Cu") (pts $points)))"""
    }

    private fun nets(count: Int, vararg nets: Pair<String, String>) = netlist(
        (1..count).joinToString("") { component("R$it", it) },
        nets.joinToString("") { (name, pins) -> net(name, *pins.map { "R$it.1" }.toTypedArray()) },
    )

    /** The nets of what is no part, by the last digits of its id. */
    private fun Board.netsOfCopper(): Map<Int, String> {
        val nets = HashMap<Int, String>()
        for (it in all<TrackSegment>() + all<Via>() + all<Zone>()) nets["${it.id}".takeLast(3).toInt()] = this.nets.name(it.net)
        return nets
    }

    private fun Board.after(netlist: Netlist, vararg answers: Pair<QuestionId, Answer>, chosen: (ChangeId) -> Boolean = { true }) =
        updated(netlist, DEFAULT_LIBRARY, BoardUpdateOptions(), Random(1), mapOf(*answers), chosen)

    private val left = QuestionId(QuestionId.Kind.COPPER_LEFT, "CLM9")

    private val old = board(
        part(1, "CLM9") + part(2, "CLM9") + part(3, "CLM12") + part(4, "CLM12") + track(10.0, 20.0, "CLM9", 101) +
            track(30.0, 40.0, "CLM12", 102) + via(12.0, "CLM9", 103) + area(60, 70, "CLM9", 104),
    )

    /** CLM9 is taken apart, and CLM12 is called that. */
    private val reused = nets(4, "CLM9" to "34", "unconnected-(R1-Pad1)" to "1", "unconnected-(R2-Pad1)" to "2")

    private fun assertDone(update: BoardUpdate, netlist: Netlist) {
        assertEquals(emptyList(), update.open)
        val again = update.board.after(netlist)
        assertEquals(emptyList(), again.notes.changes(), "a second update has nothing to do")
        assertEquals(emptyList(), again.open)
        assertEquals(update.board.netsOfCopper(), again.board.netsOfCopper())
    }

    /** Another footprint is held only where copper around it comes apart by it, and never changes that copper. */
    @Test
    fun anotherFootprintIsAskedAboutWhereTracksMissIt() {
        val (near, wide) = listOf("Near" to 2, "Wide" to 4).map { (name, at) ->
            resistor("REF**", "1" to "", "2" to "", source = "TestLib:$name").replace("(at 2 0)", "(at $at 0)")
        }
        val libraries = libraries(near, wide)
        val pins = net("A", "R1.1") + net("B", "R1.2")
        val part = resistor("R1", "1" to "A", "2" to "B", symbol = 1).replace("(at 100 100)", "(at 10 0)")
        val bare = board(part)
        val board = board(part + track(12.0, 12.4, "B", 101) + track(13.9, 14.0, "A", 102))
        fun Board.changed(name: String, chosen: (ChangeId) -> Boolean = { true }) = updated(
            netlist(component("R1", 1, footprint = "TestLib:$name"), pins),
            libraries,
            BoardUpdateOptions(exchange = FootprintExchange(alignsPads = false, keepsFields = true)),
            Random(1),
            chosen = chosen,
        )
        assertEquals(emptyList(), bare.changed("Wide").open)
        assertEquals(emptyList(), board.changed("Near").open)
        val update = board.changed("Wide")
        val question = update.open.single() as Question.OtherFootprint
        assertEquals(listOf("R1", "Wide", 1, 1), question.run { listOf(reference, now, missing, touching) })
        assertEquals(board.all<TrackSegment>().toList(), update.board.all<TrackSegment>().toList())
        val held = board.changed("Wide") { it !in question.holds }
        assertEquals("R_0603", held.board.footprint("R1").source.name)
        assertEquals(listOf(question), held.board.changed("Wide").open)
        assertEquals(emptyList(), update.board.changed("Wide").open, "it was made, and the rest is for the board check")
    }

    @Test
    fun leftCopperSaysWhatItIs() {
        val question = old.after(reused).open.single() as Question.CopperLeft
        assertEquals(CopperCount(1, 1, 1), question.copper)
        assertEquals(
            setOf("R1" to "unconnected-(R1-Pad1)", "R2" to "unconnected-(R2-Pad1)"),
            question.pads.map { it.reference to it.net }.toSet(),
        )
    }

    @Test
    fun leftCopperGoesAway() {
        val update = old.after(reused, left to Answer.Remove)
        assertEquals(mapOf(102 to "CLM9"), update.board.netsOfCopper())
        assertEquals("CLM9", update.board.netOf("R3", "1"))
        assertDone(update, reused)
    }

    @Test
    fun leftCopperIsKeptUnderAnotherName() {
        val update = old.after(reused, left to Answer.Keep("OLD"))
        assertEquals(mapOf(101 to "OLD", 102 to "CLM9", 103 to "OLD", 104 to "OLD"), update.board.netsOfCopper())
        assertEquals("unconnected-(R1-Pad1)", update.board.netOf("R1", "1"))
        assertEquals(listOf("OLD"), update.board.nets.table.items.filter { it.isOwn }.map { it.name })
        val again = update.board.after(reused)
        assertEquals(emptyList(), again.notes.changes())
        assertEquals(update.board.netsOfCopper(), again.board.netsOfCopper())
    }

    @Test
    fun anOwnNetIsAskedAboutWhenItsNameIsTaken() {
        val kept = old.after(reused, left to Answer.Keep())
        val own = QuestionId(QuestionId.Kind.OWN_NAME, "CLM9")
        assertEquals(listOf(own), kept.open.filterIsInstance<Question.OwnName>().map { it.id })
        assertEquals("CLM12", kept.board.netOf("R3", "1"))
        val apart = kept.board.after(reused, own to Answer.Keep("OLD"))
        assertEquals(mapOf(101 to "OLD", 102 to "CLM9", 103 to "OLD", 104 to "OLD"), apart.board.netsOfCopper())
        val one = kept.board.after(reused, own to Answer.IsNet("CLM9"))
        assertEquals(setOf("CLM9"), one.board.netsOfCopper().values.toSet())
        assertDone(one, reused)
        // Both can be said at once.
        val atOnce = old.after(reused, left to Answer.Keep(), own to Answer.IsNet("CLM9"))
        assertEquals(setOf("CLM9"), atOnce.board.netsOfCopper().values.toSet())
    }

    @Test
    fun leftCopperIsHandedToANet() {
        val netlist = nets(4, "CLM12" to "34", "unconnected-(R1-Pad1)" to "1", "unconnected-(R2-Pad1)" to "2")
        val asked = old.after(netlist, left to Answer.IsNet("CLM12")).open.map { it as Question.Joined }
        assertEquals(setOf("R1", "R2"), asked.map { it.pin.reference }.toSet())
        for (question in asked) assertEquals(listOf(uuid(101)), question.piece)
        val kept = asked.map { it.id to Answer.Keep() }.toTypedArray()
        val update = old.after(netlist, left to Answer.IsNet("CLM12"), *kept)
        assertEquals(setOf("CLM12"), update.board.netsOfCopper().values.toSet())
        assertDone(update, netlist)
        // Pins that are not to leave yet stay with the copper.
        val waits = old.after(netlist, left to Answer.IsNet("CLM12"), chosen = { false })
        assertEquals("CLM12", waits.board.netOf("R1", "1"))
        assertEquals(asked.map { it.id }, waits.board.after(netlist).open.map { it.id })
        // A net that the schematic does not have is no answer.
        assertEquals(listOf(left), old.after(netlist, left to Answer.IsNet("NOPE")).open.map { it.id })
    }

    @Test
    fun aSplitNetIsOneOfItsHalves() {
        val whole = board((1..4).joinToString("") { part(it, "BUS") } + track(10.0, 20.0, "BUS", 101) + via(12.0, "BUS", 102))
        val halves = nets(4, "A" to "12", "B" to "34")
        val split = QuestionId(QuestionId.Kind.SPLIT, "BUS")
        assertEquals(listOf(split), whole.after(halves).open.map { it.id })
        assertEquals(listOf(id(102)), (whole.after(halves).open.single() as Question.Split).loose.map { "$it" })
        val update = whole.after(halves, split to Answer.IsNet("B"))
        assertEquals(mapOf(101 to "A", 102 to "B"), update.board.netsOfCopper())
        assertDone(update, halves)
    }

    @Test
    fun anAreaOfASplitNetIsAskedAboutWhereItReachesPadsOfBoth() {
        val pads = (1..4).joinToString("") { part(it, "BUS") }
        val halves = nets(4, "A" to "12", "B" to "34")
        val apart = board(pads + area(5, 25, "BUS", 101) + area(25, 45, "BUS", 102)).after(halves)
        assertEquals(emptyList(), apart.open)
        assertEquals(mapOf(101 to "A", 102 to "B"), apart.board.netsOfCopper())
        val over = board(pads + area(5, 45, "BUS", 101)).after(halves).open.single() as Question.Split
        assertEquals(listOf(id(101)), over.loose.map { "$it" })
    }

    @Test
    fun netsThatAreJoinedAreAskedAboutWhereCopperGoesToAnother() {
        val two = board((1..4).joinToString("") { part(it, if (it < 3) "A" else "B") } + track(10.0, 20.0, "A", 101))
        val one = nets(4, "B" to "1234")
        val question = two.after(one).open.single() as Question.Merged
        assertEquals(listOf("A", "B"), listOf(question.net, question.into))
        assertEquals(CopperCount(tracks = 1, vias = 0, areas = 0), question.copper)
        val kept = two.after(one) { it !in question.holds }
        assertEquals(mapOf(101 to "A"), kept.board.netsOfCopper())
        assertEquals("A", kept.board.netOf("R1", "1"))
        val joined = two.after(one, question.id to Answer.Schematic)
        assertEquals(mapOf(101 to "B"), joined.board.netsOfCopper())
        assertDone(joined, one)
        // Without copper nothing is to be said, as with a mere new name.
        assertEquals(emptyList(), board((1..4).joinToString("") { part(it, if (it < 3) "A" else "B") }).after(one).open)
        assertEquals(emptyList(), two.after(nets(4, "C" to "12", "B" to "34")).open)
    }

    @Test
    fun aNetWithoutPartsIsTheOneOfItsNameOrNot() {
        val board = board(track(10.0, 20.0, "BUS", 101))
        val netlist = nets(1, "BUS" to "1")
        val same = QuestionId(QuestionId.Kind.SAME_NAME, "BUS")
        assertEquals(listOf(same), board.after(netlist).open.map { it.id })
        assertEquals(setOf("BUS"), board.after(netlist, same to Answer.IsNet("BUS")).board.netsOfCopper().values.toSet())
        val another = board.after(netlist, same to Answer.IsAnother)
        assertEquals(listOf(QuestionId.Kind.COPPER_LEFT), another.open.map { it.id.kind })
        assertEquals("BUS_1", another.board.netsOfCopper()[101])
        assertEquals("BUS", another.board.netOf("R1", "1"))
        assertEquals(another.open, another.board.after(netlist).open, "it is asked about again under its free name")
        val gone = board.after(netlist, same to Answer.IsAnother, QuestionId(QuestionId.Kind.COPPER_LEFT, "BUS_1") to Answer.Remove)
        assertEquals(emptyMap(), gone.board.netsOfCopper())
    }

    @Test
    fun leftCopperMakesRoomForTheNetThatHasItsName() {
        assertTrue((old.after(reused).open.single() as Question.CopperLeft).isNameUsed)
        val update = old.after(reused, left to Answer.IsAnother)
        assertEquals("CLM9_1", update.board.netsOfCopper()[101])
        assertEquals("CLM9", update.board.netOf("R3", "1"))
        val question = update.board.after(reused).open.single() as Question.CopperLeft
        assertEquals("CLM9_1" to false, question.net to question.isNameUsed)
    }

    /** R1 to R2 and R3 to R4, each joined by a track. */
    private val pairs = board(
        (1..4).joinToString("") { part(it, if (it < 3) "A" else "B") } + track(10.0, 20.0, "A", 101) + track(30.0, 40.0, "B", 102),
    )

    @Test
    fun eachPinThatLeftIsAskedAboutAndHeld() {
        val swapped = nets(4, "A" to "14", "B" to "32")
        val open = pairs.after(swapped).open
        assertEquals(2, open.size)
        val pins = open.map { (it as Question.Joined).pin.reference }.toSet()
        // What is held back stays as it was, so that the same is asked the next time.
        val held = open.flatMap { it.holds }.toSet()
        val left = pairs.after(swapped) { it !in held }.board
        assertEquals(pairs.netsOfCopper(), left.netsOfCopper())
        assertEquals(open.map { it.id }, left.after(swapped).open.map { it.id })
        val first = open.first() as Question.Joined
        val one = pairs.after(swapped, first.id to Answer.Remove) { it !in held - first.holds }
        assertEquals(1, one.board.netsOfCopper().size)
        assertEquals(pins - first.pin.reference, one.board.after(swapped).open.map { (it as Question.Joined).pin.reference }.toSet())
    }

    /** A swap at both ends takes the tracks along, so nothing is asked. */
    @Test
    fun tracksWhosePadsAreStillTogetherAreNotAskedAbout() {
        val update = pairs.after(nets(4, "A" to "34", "B" to "12"))
        assertEquals(emptyList(), update.open)
        for (i in 0..1) assertEquals(update.board.netOf("R${1 + 2 * i}", "1"), update.board.netsOfCopper()[101 + i])
    }

    /** R1 to R2 to R3 along one line, with a joint between the last two, from which it goes on to R4. */
    private val line = board(
        (1..4).joinToString("") { part(it, "BUS") } + track(10.0, 20.0, "BUS", 101) + track(20.0, 25.0, "BUS", 102) +
            track(25.0, 30.0, "BUS", 103) + track(30.0, 40.0, "BUS", 104),
    )

    @Test
    fun onlyThePieceToAPadThatLeftIsRemoved() {
        for (now in listOf("unconnected-(R1-Pad1)", "OTHER")) {
            val netlist = nets(5, "BUS" to "234", now to if (now == "OTHER") "15" else "1")
            val update = line.after(netlist)
            val question = update.open.single() as Question.Joined
            assertEquals(listOf(uuid(101)), question.piece)
            assertEquals(4, question.pads.size)
            assertEquals(4, update.board.netsOfCopper().size)
            val change = update.notes.changes().single { it.id.kind == ChangeId.Kind.NET && "R1" in it.texts[0] }
            assertEquals(ChangeEffect.MOVES_COPPER, change.effect)
            val removed = line.after(netlist, question.id to Answer.Remove)
            assertEquals(setOf(102, 103, 104), removed.board.netsOfCopper().keys)
            assertDone(removed, netlist)
            assertDone(line.after(netlist, question.id to Answer.Keep()), netlist)
        }
    }

    @Test
    fun anAreaOnSeveralNetsIsPutOnOne() {
        val whole = board((1..7).joinToString("") { part(it, "BUS") } + area(5, 45, "BUS", 101))
        val netlist = nets(7, "A" to "12", "B" to "34", "BUS" to "567")
        val split = QuestionId(QuestionId.Kind.SPLIT, "BUS")
        val asked = QuestionId(QuestionId.Kind.AREA, "${uuid(101)}")
        val first = whole.after(netlist, split to Answer.IsNet("BUS"))
        assertEquals(listOf("A", "B"), (first.open.single() as Question.AreaOnSeveral).nets)
        assertEquals("B", whole.after(netlist, split to Answer.IsNet("BUS"), asked to Answer.IsNet("B")).board.netsOfCopper()[101])
        assertEquals(emptyMap(), whole.after(netlist, split to Answer.IsNet("BUS"), asked to Answer.Remove).board.netsOfCopper())
    }

    @Test
    fun mergesAreKnownForWhatTheyAre() {
        val merged = nets(4, "CLM9" to "1234")
        fun BoardUpdate.ofNets() = notes.changes().filter { it.id.kind == ChangeId.Kind.NET }
        val changes = old.after(merged).ofNets()
        assertEquals(setOf(ChangeEffect.MOVES_COPPER), changes.map { it.effect }.toSet(), "$changes")
        // Nothing of it is done where only what flows is chosen.
        val flows = changes.filter { it.effect == ChangeEffect.FLOWS }.map { it.id }.toSet()
        assertEquals(old.netsOfCopper(), old.after(merged, chosen = { it in flows }).board.netsOfCopper())
        val renamed = old.after(nets(4, "CLM9" to "12", "CLM13" to "34")).ofNets()
        assertEquals(setOf(ChangeEffect.FLOWS), renamed.map { it.effect }.toSet())
    }

    @Test
    fun ownNetsAreSavedAndOnlyTheyNeedANewerVersion() {
        fun saved(board: Board): Pair<String, Board> {
            val shelves = BoardShelves().updated(mapOf("a" to board))
            val bytes = writeBoardFiles(BoardContents(board), "a", shelves).board
            return bytes.decodeToString() to readBoardFiles(bytes, "a", shelves).board
        }
        assertTrue("version: 1\n" in saved(old).first)
        val (text, read) = saved(old.after(reused, left to Answer.Keep("OLD")).board)
        assertTrue("version: 2\n" in text && "own nets: [OLD]\n" in text, text)
        assertEquals(listOf("OLD"), read.nets.table.items.filter { it.isOwn }.map { it.name })
        assertEquals(emptyList(), read.after(reused).open)
    }

    /** With all answered nothing is left to ask or do, and only what a person has said to remove is gone. */
    @Test
    fun answersLeaveNothingOpen() {
        val random = Random(7)
        val names = listOf("A", "B", "C", "D")
        repeat(400) { round ->
            val before = List(4) { names[random.nextInt(3)] }
            val was = board(
                (1..4).joinToString("") { part(it, before[it - 1]) } + (1..4).joinToString("") {
                    val end = it * 10.0 + if (it < 4 && before[it] == before[it - 1]) 10 else 3
                    track(it * 10.0, end, before[it - 1], 100 + it) + via(it * 10.0 + 5, before[it - 1], 200 + it)
                } + area(60, 70, before[0], 301),
            )
            // A pin can be on nothing too, which is a net of its own with a made-up name.
            val after = List(4) { i -> if (random.nextInt(5) == 0) "unconnected-(R${i + 1}-Pad1)" else names[random.nextInt(4)] }
            val byNet = after.indices.groupBy { after[it] }.map { (name, at) -> name to at.joinToString("") { "${it + 1}" } }
            val design = nets(4, *byNet.toTypedArray())
            val answers = HashMap<QuestionId, Answer>()
            var update = was.after(design)
            while (update.open.isNotEmpty()) {
                val open = update.open.filter { it.id !in answers }
                assertTrue(open.isNotEmpty(), "$round: an answer did nothing, $answers ${update.open}")
                for (question in open) answers[question.id] = random.answerTo(question, byNet.map { it.first })
                update = was.after(design, *answers.toList().toTypedArray())
            }
            val text = "$round: $before $after $answers"
            for (i in 1..4) assertEquals(after[i - 1], update.board.netOf("R$i", "1"), text)
            if (Answer.Remove !in answers.values) assertEquals(9, update.board.netsOfCopper().size, text)
            val own = update.board.nets.table.items.filter { it.isOwn }.map { it.name }
            assertEquals(emptySet(), update.board.netsOfCopper().values.toSet() - after - own, text)
            val again = update.board.after(design)
            assertEquals(emptyList(), again.notes.changes(), text)
            assertEquals(emptyList(), again.open, text)
            assertEquals(update.board.netsOfCopper(), again.board.netsOfCopper(), text)
        }
    }
}
