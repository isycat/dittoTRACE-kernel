package dittotrace.board.channels

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Group
import dittotrace.board.Net
import dittotrace.board.Nets
import dittotrace.board.Track
import dittotrace.board.editing.grouped
import dittotrace.board.editing.withPasted
import dittotrace.board.editing.withoutUnusedNets
import dittotrace.board.find
import dittotrace.drawing.Figure
import dittotrace.expressions.Value
import dittotrace.model.Layer
import dittotrace.model.LibraryId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class BlockLayoutTest {
    private fun layout(board: Board, group: String, block: Board): BlockLayout = layoutOf(board, board.handle(group), block)

    private fun layoutOf(board: Board, group: Int, block: Board) = channelsOf(board).withBlockLayout(group, factsOf(block))

    private fun applied(board: Board, group: String, block: Board): Board = when (val layout = layout(board, group, block)) {
        is BlockLayout.Done -> layout.board
        is BlockLayout.Failed -> fail(layout.reasons.joinToString("\n"))
    }

    private fun Board.isIn(group: String, item: BoardItem) = item.id in group(group).members

    private val twoParts = boardOf(
        part("R3", "NET1", at = "50 50"),
        part("R4", "NET1", at = "60 50"),
        group("target", "R3", "R4"),
        silkLine("52 52", "58 52", id = "other"),
        part("X1", "BOARD_NET", at = "200 200"),
    )

    @Test
    fun drawingsAndTracksComeWithTheParts() {
        val block = boardOf(
            part("R1", "NET1"),
            part("R2", "NET1", at = "10 0"),
            silkRectangle("-2 -2", "12 2"),
            track("4 2", "6 2", "BLOCK_ONLY"),
            track("4 -2", "6 -2", "BOARD_NET"),
        )
        val once = applied(twoParts, "target", block)
        assertFalse(assertIs<BlockLayout.Done>(layout(twoParts, "target", block)).isLike(twoParts))
        assertTrue(assertIs<BlockLayout.Done>(layout(once, "target", block)).isLike(once))
        val done = applied(once, "target", block)
        assertEquals(listOf("", "BOARD_NET"), done.all<Track>().map { done.nets.name(it.net) }.sorted())
        val shapes = done.all<BoardShape>()
        assertEquals(2, shapes.size)
        assertTrue(shapes.any { it.id == idOf("other") })
        val copy = shapes.single { done.isIn("target", it) }
        assertEquals(mm(48.0, 48.0), (copy.figure as Figure.Rectangle).start)
        assertNull(done.nets.find("BLOCK_ONLY"))
    }

    @Test
    fun aWholeBlockIsPlacedInAGroupThatKnowsItsSource() {
        val source = LibraryId("Blocks", "Pair")
        val block = boardOf(part("R1", "NET1"), part("R2", "NET1", at = "10 0"), track("4 2", "6 2", "NET1"), group("inner", "R1", "R2"))
        val pasted = twoParts.withPasted(block.grouped(source, idOf("block")), Random(3)).board
        val group = pasted.all<Group>().single { it.source == source }
        assertEquals("Pair", group.name)
        assertEquals(2, group.members.size)
        assertTrue(assertIs<BlockLayout.Done>(layoutOf(pasted, pasted.handles.getValue(group.id), block)).isLike(pasted))
    }

    @Test
    fun textsTurnOnceWithTheirPart() {
        fun turned(text: String, angle: Int) = text.replace("(at 0 2 0)", "(at 0 2 $angle)")
        val block = boardOf(turned(part("R1", "NET1"), 10), turned(part("R2", "NET1", at = "10 0"), 10))
        val board = boardOf(part("R3", "NET1", at = "50 50 45"), part("R4", "NET1", at = "60 50 45"), group("target", "R3", "R4"))
        val done = applied(board, "target", block)
        for (name in listOf("R3", "R4")) {
            val own = done.part(name)
            assertEquals(45.0, own.transform.rotation.degrees, 1e-9)
            val source = block.part("R1").fields.first { it.name == "Value" }.text
            assertEquals(source.content.format.angle, own.fields.first { it.name == "Value" }.text.content.format.angle)
        }
    }

    @Test
    fun partsArePairedByTheirSymbolsWhereTheNetsDiffer() {
        for (isNested in listOf(false, true)) {
            fun path(sheet: String, part: String) =
                if (isNested) "/${idOf(sheet)}/${idOf(part)}/${idOf("symbol")}" else "/${idOf("symbol $part")}"
            val block = boardOf(part("J5", "", path = path("block", "A")), part("J6", "", at = "10 0", path = path("block", "B")))
            val shared = "Net-(J1-Pin_1)"
            val board = boardOf(
                part("J1", shared, at = "50 50", path = path("board", "A")),
                part("J2", shared, at = "80 80", path = path("board", "B")),
                group("target", "J1", "J2"),
            )
            assertIs<CircuitMatch.Different>(Circuit(block.parts("J5", "J6")).match(Circuit(board.parts("J1", "J2"))))
            val done = applied(board, "target", block)
            assertEquals(mm(10.0, 0.0), done.part("J2").at - done.part("J1").at)
        }
    }

    @Test
    fun equalTextsOnBothSidesStayOnTheirs() {
        fun switch(name: String, at: String) = part(
            name,
            "NET1",
            at = at,
            more = listOf("F.SilkS", "B.SilkS").joinToString(" ") { "(fp_text user \"\${REFERENCE}\" (at 0 -8 0) (layer \"$it\"))" },
        )
        val block = boardOf(switch("SW1", "0 0"), switch("SW2", "10 0"))
        val board = boardOf(switch("SW3", "50 50"), switch("SW4", "60 50"), group("target", "SW3", "SW4"))
        val done = applied(board, "target", block)
        for (name in listOf("SW3", "SW4")) {
            val layers = done.part(name).drawings.filterIsInstance<BoardText>().map { it.layer }
            assertEquals(setOf(Layer.FRONT_SILK, Layer.BACK_SILK), layers.toSet())
            assertEquals(2, layers.size)
        }
    }

    private val drawingOnly = arrayOf(silkLine("49 49", "51 49", id = "old"), group("target", "old"))

    @Test
    fun blocksWithoutPartsTakeThePlaceOfWhatIsInTheGroup() {
        val block = boardOf(silkRectangle("-2 -2", "2 2"))
        val once = applied(boardOf(*drawingOnly), "target", block)
        val shape = once.all<BoardShape>().single()
        assertTrue(shape.figure is Figure.Rectangle && once.isIn("target", shape))
        val twice = applied(once, "target", block)
        assertEquals(shape.figure, twice.all<BoardShape>().single().figure)
    }

    @Test
    fun copperWithoutPartsHasNoNet() {
        val block = boardOf(track("-2 0", "2 0", "NET1"))
        val layout = assertIs<BlockLayout.Done>(layout(boardOf(*drawingOnly), "target", block))
        assertTrue(layout.lacksNets)
        val copy = layout.board.all<Track>().single()
        assertEquals(Nets.NONE, copy.net)
        assertTrue(layout.board.isIn("target", copy))
        assertTrue(copy.start.x > 30 * MM)
    }

    @Test
    fun routingOfOtherGroupsAndNetsStays() {
        val board = boardOf(
            silkLine("49 49", "51 49", id = "old"),
            track("46 49", "48 49", "NET1", id = "previous"),
            group("target", "old", "previous"),
            track("47 45", "49 45", id = "sibling"),
            group("other", "sibling"),
            track("47 53.5", "49 53.5", id = "loose"),
            track("46 47", "48 47", "NET2", id = "unrelated"),
            track("46 51.5", "48 51.5", "NET1", id = "locked", more = "(locked yes)"),
            silkRectangle("45 44", "52 55", id = "frame"),
            group("wide", "frame"),
        )
        val done = applied(board, "target", boardOf(track("-2 0", "2 0", "NET1")))
        val left = done.all<Track>().mapTo(HashSet()) { it.id }
        for (name in listOf("sibling", "loose", "unrelated", "locked")) assertTrue(idOf(name) in left, name)
        assertFalse(idOf("previous") in left)
        assertEquals(5, left.size)
    }

    /** A track that the block had before and that was changed by hand is loose, but on a net of the group and between its items. */
    @Test
    fun looseRoutingOnNetsOfTheGroupIsReplaced() {
        val board = boardOf(
            part("R3", "NET1", at = "50 50"),
            part("R4", "NET1", at = "60 50"),
            group("target", "R3", "R4"),
            track("52 50", "58 50", "NET1", id = "stale"),
        )
        val block = boardOf(part("R1", "NET1"), part("R2", "NET1", at = "10 0"), track("0 0", "10 0", "NET1"))
        val copy = applied(board, "target", block).all<Track>().single()
        assertEquals(mm(50.0, 50.0) to mm(60.0, 50.0), copy.start to copy.end)
    }

    /** The parts that are equal but for their values were mirrored by an earlier version that paired them up the wrong way. */
    @Test
    fun equalPartsArePlacedByTheirValues() {
        val places = mapOf("NC_0" to (0.0 to 0.0), "NC_1" to (0.0 to 7.9), "NO_0" to (-3.58 to 2.28), "NO_1" to (3.58 to 5.62))
        val mirrored = mapOf("NC_0" to "40 40", "NC_1" to "40 47.9", "NO_0" to "43.58 42.28", "NO_1" to "36.42 45.62")
        val own = places.keys.zip(listOf("J3", "J5", "J6", "J7"))
        val others = places.keys.zip(listOf("J8", "J9", "J10", "J11"))
        val block = boardOf(
            own.map { (value, name) -> part(name, "net_$name", value = value, at = places.getValue(value).let { (x, y) -> "$x $y" }) },
        )
        val board = boardOf(
            others.map { (value, name) ->
                part(name, "net_$name", value = value, at = mirrored.getValue(value), path = "/${idOf("symbol $name")}")
            } + group("target", others.map { it.second }),
        )
        val done = applied(board, "target", block)
        for ((value, name) in others) assertEquals(places.getValue(value).let { (x, y) -> mm(40 + x, 40 + y) }, done.part(name).at)
    }

    /** Both boards have a net that is called after a pin of another part of the same reference. */
    @Test
    fun equalNamesThatPinsGaveSayNothing() {
        fun pair(kind: String, led: String, resistor: String, net: String, at: Int) = arrayOf(
            part(led, "GND", net, source = "TestLib:LED_$kind", at = "$at 0"),
            part(resistor, net, "+3V3", at = "$at 5"),
        )
        val block = boardOf(*pair("A", "D3", "R27", "Net-(D3-A)", 0), *pair("B", "D4", "R30", "Net-(D4-A)", 10))
        val board = boardOf(
            *pair("A", "D2", "R1", "Net-(D2-A)", 50),
            *pair("B", "D3", "R2", "Net-(D3-A)", 80),
            group("target", "D2", "R1", "D3", "R2"),
        )
        val done = applied(board, "target", block)
        assertEquals(mm(10.0, 0.0), done.part("D3").at - done.part("D2").at)
        assertEquals(mm(10.0, 0.0), done.part("R2").at - done.part("R1").at)
    }

    @Test
    fun netsThatNothingIsOnGo() {
        val board = boardOf(part("R1", "PAD_NET"), track("0 0", "2 0", "TRACK_NET")).let {
            it.copy(nets = it.nets.edited { named("Net-(D3-A)") })
        }
        val nets = board.withoutUnusedNets().nets
        assertNotNull(nets.find("PAD_NET"))
        assertNotNull(nets.find("TRACK_NET"))
        assertNull(nets.find("Net-(D3-A)"))
    }
}
