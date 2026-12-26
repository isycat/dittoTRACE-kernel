package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardLayers
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.ItemKey
import dittotrace.board.TrackSegment
import dittotrace.board.changeTo
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.model.Command
import dittotrace.model.CommandSeries
import dittotrace.model.Document
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.testkit.kicadFile
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val MM = 1_000_000

class BoardCommandsTest {
    private val random = Random(1)
    private val seed = Uuid(3, 5)

    private fun newId() = Uuid.random(random)

    private fun at(x: Int, y: Int) = Point(x * MM, y * MM)

    private fun track(from: Point, to: Point, isLocked: Boolean = false) =
        TrackSegment(newId(), from, to, MM / 5, Layer.FRONT_COPPER, isLocked = isLocked)

    private fun line(from: Point, to: Point) = BoardShape(newId(), Graphic(Figure.Segment(from, to), Stroke(MM / 10)), Layer.FRONT_SILK)

    private fun box(from: Point, to: Point) = BoardShape(newId(), Graphic(Figure.Rectangle(from, to), Stroke(MM / 10)), Layer.FRONT_SILK)

    private fun board(vararg items: BoardItem) =
        Board(layers = BoardLayers(LayerSet.copper(2) + Layer.FRONT_SILK)).edited { items.forEach(::add) }

    private fun Command<Board>.on(board: Board): Board = assertIs<Outcome.Done<Board>>(applyTo(board)).design

    private fun Command<Board>.refusedOn(board: Board): List<Int> = assertIs<Outcome.Refused>(applyTo(board)).items

    private fun Board.track(handle: Int) = (items[handle] as TrackSegment).run { start to end }

    @Test
    fun itemsAreAddedChangedAndDeleted() {
        val document = Document(board())
        val first = track(at(0, 0), at(5, 0))
        document.run(AddItems(listOf(first, track(at(5, 0), at(5, 5)))))
        document.run(ChangeItems(mapOf(ItemKey(0) to first.copy(width = MM))))
        assertEquals(MM, (document.current.items[0] as TrackSegment).width)
        document.run(DeleteItems(setOf(1)))
        assertEquals(listOf(0), document.current.items.handles.toList())
        assertEquals(listOf("Delete", "Change", "Add"), document.undoable)
        repeat(2) { document.undo() }
        assertEquals(first, document.current.items[0])
        assertEquals(2, document.current.items.size)
        assertEquals(listOf(0), AddItems(listOf(first)).refusedOn(document.current))
        assertEquals(listOf(7), ChangeItems(mapOf(ItemKey(7) to first)).refusedOn(document.current))
    }

    @Test
    fun groupsMoveAsOne() {
        val tracks = board(track(at(0, 0), at(1, 0)), track(at(1, 0), at(2, 0)), track(at(9, 9), at(9, 8)))
        val board = GroupItems(setOf(0, 1), newId()).on(tracks)
        val moved = MoveItems(setOf(3), at(1, 1)).on(board)
        assertEquals(at(1, 1) to at(2, 1), moved.track(0))
        assertEquals(at(2, 1) to at(3, 1), moved.track(1))
        assertSame(board.items[2], moved.items[2])
        val turned = TurnItems(setOf(3), Point.ZERO, Angle.QUARTER).on(board)
        assertTrue(turned.track(1).second.x == 0)
        val flipped = FlipItems(setOf(3), Point.ZERO, Flip.LEFT_RIGHT).on(board)
        assertEquals(Layer.BACK_COPPER, (flipped.items[1] as TrackSegment).layer)
        assertEquals(at(-1, 0) to at(-2, 0), flipped.track(1))
        assertEquals(at(-1, 0) to at(-2, 0), MirrorItems(setOf(3), Segment(Point.ZERO, at(0, 1))).on(board).track(1))
        assertSame(board, MoveItems(setOf(3), Point.ZERO).on(board))
    }

    @Test
    fun aGroupThatLosesAllItHasGoesToo() {
        val tracks = Array(3) { track(at(it, 0), at(it, 1)) }
        val inner = GroupItems(setOf(0, 1), newId()).on(board(*tracks))
        val nested = GroupItems(setOf(3), newId()).on(inner)
        assertEquals(listOf(tracks[1].id), (DeleteItems(setOf(0)).on(nested).items[3] as Group).members)
        assertEquals(listOf(2), DeleteItems(setOf(0, 1)).on(nested).items.handles.toList())
        assertEquals(listOf(2), DeleteItems(setOf(4)).on(nested).items.handles.toList())
        val taken = UngroupItems(setOf(3)).on(nested)
        assertEquals(tracks.take(2).map { it.id }, (taken.items[4] as Group).members)
        assertEquals(listOf(0), UngroupItems(setOf(0)).refusedOn(nested))
        val regrouped = GroupItems(setOf(0, 1), newId()).on(inner)
        assertNull(regrouped.items.find(3))
        assertEquals(1, regrouped.all<Group>().size)
    }

    @Test
    fun whatIsLockedStays() {
        val board = GroupItems(setOf(0, 1), newId()).on(board(track(at(0, 0), at(1, 0), isLocked = true), track(at(1, 0), at(2, 0))))
        val commands = listOf(
            MoveItems(setOf(2), at(1, 0)),
            TurnItems(setOf(2), Point.ZERO, Angle.QUARTER),
            FlipItems(setOf(2), Point.ZERO),
            DeleteItems(setOf(2)),
            MirrorItems(setOf(2), Segment(Point.ZERO, at(1, 0))),
        )
        for (command in commands) assertEquals(listOf(0), command.refusedOn(board), command.name)
        val loose = (board.items[0] as TrackSegment).copy(isLocked = false)
        val series = CommandSeries("Unlock and Move", listOf(ChangeItems(mapOf(ItemKey(0) to loose)), commands[0]))
        assertEquals(at(1, 0) to at(2, 0), series.on(board).track(0))
    }

    @Test
    fun aCommandMakesTheSameEachTime() {
        val corner = board(line(at(0, 0), at(9, 0)), line(at(9, 0), at(9, 9)), box(at(20, 0), at(30, 9)), box(at(25, 5), at(40, 20)))
        val commands = listOf(
            ChangeCorners(listOf(0, 1), CornerStyle.Round(MM), seed) to 5,
            ChangeCorners(listOf(0, 1), CornerStyle.Cut(MM), seed) to 5,
            MergeShapes(listOf(2, 3), Merging.UNION, seed) to 3,
            MergeShapes(listOf(2, 3), Merging.INTERSECTION, seed) to 3,
            DrawOutset(listOf(ItemKey(2)), Outset(MM), seed) to 12,
            ConvertToLines(listOf(2), LineKind.TRACKS, Conversion(Layer.FRONT_COPPER), MM, seed) to 7,
            ConvertToArc(0, seed) to 5,
            DuplicateItems(setOf(0, 2), seed) to 6,
            PasteItems(corner.piece(listOf(corner.items[2].id)), seed) to 5,
            MakeArray(listOf(3), ItemArray.Circle(6, at(50, 50)), seed) to 9,
        )
        for ((command, count) in commands) {
            val made = command.on(corner)
            assertEquals(count, made.items.size, command.name)
            assertContentEquals(writeBoard(made), writeBoard(command.on(corner)), command.name)
        }
        assertEquals(listOf(0, 2), ExtendLines(0, 2).refusedOn(corner))
        assertEquals(listOf(2), ChangeCorners(listOf(2), CornerStyle.Round(50 * MM), seed).refusedOn(corner))
        assertSame(corner, CleanShapes(seed).on(corner))
        assertEquals(0, ClearLayer(Layer.FRONT_SILK).on(corner).items.size)
    }

    @Test
    fun workOnABoardGetsOnItWhileOthersEditIt() {
        val start = board(track(at(0, 0), at(1, 0)), track(at(1, 0), at(2, 0)), track(at(5, 5), at(6, 6)))
        val worked = start.copy(variants = mapOf("V" to "")).edited {
            remove(0)
            set(1, (get(1) as TrackSegment).copy(width = MM))
            add(track(at(3, 3), at(4, 4)))
        }
        val change = start.changeTo(worked, "Work")
        val document = Document(start)
        document.run(change)
        assertContentEquals(writeBoard(worked), writeBoard(document.current))
        assertEquals(worked.items.handles.toList(), document.current.items.handles.toList())
        assertEquals(listOf(0, 1), change.refusedOn(document.current))
        document.undo()
        assertSame(start, document.current)

        val other = track(at(8, 8), at(9, 9))
        document.run(AddItems(listOf(other)))
        document.run(MoveItems(setOf(2), at(1, 1)))
        document.run(change)
        assertEquals(other, document.current.items[3])
        assertEquals(at(3, 3) to at(4, 4), document.current.track(4))
        assertEquals(at(6, 6) to at(7, 7), document.current.track(2))
        assertEquals(setOf("V"), document.current.variants.keys)

        assertEquals(listOf(1), change.refusedOn(MoveItems(setOf(1), at(1, 1)).on(start)))
        assertEquals(emptyList(), change.refusedOn(AddVariant("W").on(start)))
        assertSame(start, start.changeTo(start, "Nothing").on(start))
    }

    @Test
    fun variantsAreCommandsToo() {
        val one = AddVariant("One", "first").on(board())
        assertEquals(emptyList(), AddVariant("one").refusedOn(one))
        val two = RenameVariant("ONE", "Two").on(one)
        assertEquals(mapOf("Two" to "first"), two.variants)
        assertEquals(mapOf("Two" to "second"), DescribeVariant("two", "second").on(two).variants)
        assertEquals(emptyMap(), RemoveVariant("Two").on(two).variants)
        assertEquals(emptyList(), RemoveVariant("One").refusedOn(two))
    }

    private fun Random.command(board: Board): Command<Board> {
        val handles = board.items.handles
        val some = List(nextInt(1, 6)) { handles[nextInt(handles.size)] }.distinct()
        val place = Point(nextInt(100 * MM), nextInt(100 * MM))
        val seed = Uuid.random(this)
        return when (nextInt(9)) {
            0 -> MoveItems(some.toSet(), Point(nextInt(-MM, MM), nextInt(-MM, MM)))
            1 -> TurnItems(some.toSet(), place, Angle.QUARTER)
            2 -> FlipItems(some.toSet(), place)
            3 -> DeleteItems(some.toSet())
            4 -> DuplicateItems(some.toSet(), seed)
            5 -> GroupItems(some.toSet(), seed)
            6 -> SwapItems(some.map { ItemKey(it) })
            7 -> PasteItems(board.piece(some.map { board.items[it].id }), seed, Pasting(PastedReferences.RENUMBER))
            else -> RenumberDuplicates(some.filterTo(HashSet()) { board.items[it] is Footprint })
        }
    }

    @Test
    fun allThatIsDoneToABoardCanBeUndoneAndRedone() {
        val start = readBoard(kicadFile("demos/pic_programmer/pic_programmer.kicad_pcb")).value
        val before = writeBoard(start)
        val document = Document(start)
        val states = ArrayList<Board>()
        val names = HashSet<String>()
        repeat(150) {
            val state = document.current
            val command = random.command(state)
            if (document.run(command) is Outcome.Done && document.current !== state) {
                states += state
                names += command.name
                // The same work done elsewhere comes to the same.
                val change = state.changeTo(document.current, command.name)
                assertEquals(document.current.items.handles.toList(), change.on(state).items.handles.toList())
                assertContentEquals(writeBoard(document.current), writeBoard(command.on(state)))
            }
        }
        assertTrue(names.size >= 8, "$names")
        val last = document.current
        for (state in states.asReversed()) {
            assertTrue(document.undo())
            assertSame(state, document.current)
        }
        assertTrue(!document.undo())
        assertContentEquals(before, writeBoard(document.current))
        repeat(states.size) { document.redo() }
        assertSame(last, document.current)
    }
}
