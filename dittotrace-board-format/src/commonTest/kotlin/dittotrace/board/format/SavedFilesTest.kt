package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.TrackSegment
import dittotrace.board.TurnOver
import dittotrace.board.Via
import dittotrace.board.flipped
import dittotrace.board.moved
import dittotrace.board.rotated
import dittotrace.drawing.format.FileShelf
import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.model.Bytes
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.plus
import dittotrace.packing.sha256
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SavedFilesTest {
    /** A board that was saved, and all that it was saved in. */
    private class Saved(val shelves: BoardShelves, val files: BoardFiles)

    private fun save(board: Board, shelves: BoardShelves = BoardShelves()): Saved {
        val updated = shelves.updated(mapOf("main" to board))
        return Saved(updated, writeBoardFiles(BoardContents(board), "main", updated))
    }

    private fun Saved.open(board: ByteArray = files.board, shelves: BoardShelves = this.shelves.readAgain()): OpenedFile =
        readBoardFiles(board, "main", shelves, files.copper)

    @Test
    fun allTargetsWriteTheSameBytes() {
        val sums = SUMS.keys.associateWith { name ->
            val saved = save(kicadBoard("qa/data/pcbnew/$name"))
            assertTrue(saved.open().hasCopper)
            sha256(saved.files.board).take(SUM_LENGTH) + " " + sha256(saved.files.copper).take(SUM_LENGTH)
        }
        assertEquals(SUMS, sums)
    }

    @Test
    fun lineEndsOfWindowsMakeNoDifference() {
        val board = kicadBoard("qa/data/pcbnew/issue25580")
        val saved = save(board)
        val footprints = saved.shelves.footprints.toByteArrays().mapValues { it.value.withLineEndsOfWindows() }
        val files = FileShelf(saved.shelves.files.toByteArrays().mapValues { Bytes(it.value) })
        val opened = saved.open(saved.files.board.withLineEndsOfWindows(), BoardShelves(FootprintShelf.of(footprints), files))
        assertEquals(emptyList(), differences(board.unfilled(), opened.board.unfilled()))
        assertContentEquals(saved.files.board, writeBoardFiles(opened.contents, "main", opened.shelves).board)
    }

    private fun ByteArray.withLineEndsOfWindows() = decodeToString().replace("\n", "\r\n").encodeToByteArray()

    /** This without its copper, which is made anew where the bytes of a board are others. */
    private fun Board.unfilled() = save(this).let { readBoardFiles(it.files.board, "main", it.shelves.readAgain()).board }

    @Test
    fun aNetThatIsThereTwiceIsJoinedAndTold() {
        val board = kicadBoard("qa/data/pcbnew/issue25580")
        val saved = save(board)
        val lines = saved.files.board.decodeToString().lines()
        val at = lines.indexOf("tracks:") + 1
        val (net, track) = lines.drop(at).dropWhile { !it.endsWith(":") || "''" in it }.take(2)
        val twice = lines.take(at) + listOf(net, track.replace(Regex("[0-9.]+,"), "1,")) + lines.drop(at)
        val opened = saved.open(twice.joinToString("\n").encodeToByteArray())
        assertTrue(opened.warnings.any { net.trim().removeSuffix(":") in it }, "${opened.warnings}")
        assertEquals(0, saved.open().warnings.count { "two places" in it })
    }

    @Test
    fun padsOnInnerLayersStayThereOnTheBack() {
        val board = kicadBoard("qa/data/pcbnew/issue25580")
        val part = board.all<Footprint>().first { it.pads.size > 1 }
        for (count in listOf(4, 6)) {
            val pads = part.pads.mapIndexed { i, pad ->
                pad.copy(
                    kind = Pad.Kind.SURFACE,
                    stack = pad.stack.copy(drill = null),
                    layers = if (i ==
                        0
                    ) {
                        Layer.inner(1) + Layer.BACK_COPPER
                    } else {
                        pad.layers
                    },
                )
            }
            val turned = part.copy(pads = pads).flipped(Point.ZERO, TurnOver(Flip.TOP_BOTTOM, count))
            val deeper = board.copy(layers = board.layers.copy(enabled = board.layers.enabled or LayerSet.copper(count))).edited {
                add(turned.copy(id = Uuid(1, 1)))
            }
            val opened = save(deeper).open().board
            assertEquals(emptyList(), differences(deeper, opened))
        }
    }

    @Test
    fun boardsStayTheSameThroughAnyEdits() {
        val random = Random(20261228)
        var board = kicadBoard("qa/data/pcbnew/issue25580")
        var shelves = BoardShelves()
        repeat(ROUNDS) { round ->
            repeat(random.nextInt(1, MOST_EDITS)) { board = edited(board, random) }
            val saved = save(board, shelves)
            val opened = saved.open()
            assertEquals(emptyList(), differences(board, opened.board), "round $round")
            assertContentEquals(saved.files.board, save(opened.board, opened.shelves).files.board, "round $round")
            shelves = saved.shelves
            if (random.nextBoolean()) {
                board = opened.board
                shelves = opened.shelves
            }
        }
    }

    private fun Random.place() = Point(nextInt(-FAR, FAR), nextInt(-FAR, FAR))

    /** The [board] after one of many kinds of edits. */
    private fun edited(board: Board, random: Random): Board {
        val handle = board.items.handles.random(random)
        val item = board.items[handle]
        val changed: BoardItem? = when (random.nextInt(EDITS)) {
            0 -> null
            1 -> item.moved(random.place())
            2 -> item.rotated(item.placeOf(), Angle(random.nextInt(1, 360).toDouble()))
            3 -> item.flipped(random.place(), TurnOver(Flip.TOP_BOTTOM, board.layers.copperCount))
            4 -> random.track(board.nets.table.handles.random(random))
            else -> item.inside(random)
        }
        return board.edited {
            when (changed?.id) {
                null -> remove(handle)
                item.id -> set(handle, changed)
                else -> add(changed)
            }
        }
    }

    private fun Random.track(net: Int) = TrackSegment(Uuid.random(this), place(), place(), nextInt(1, FAR), Layer.BACK_COPPER, net)

    private fun BoardItem.placeOf() = if (this is Footprint) transform.offset else Point.ZERO

    /** This with another text, size or number of pads. */
    private fun BoardItem.inside(random: Random): BoardItem = when (this) {
        is Footprint -> if (random.nextBoolean()) {
            copy(fields = fields.map { it.withValue(if (random.nextBoolean()) ODD_TEXT else it.value) })
        } else {
            copy(pads = pads.drop(1).map { if (random.nextBoolean()) it.copy(at = random.place()) else it })
        }

        is TrackSegment -> copy(width = random.nextInt(1, FAR))
        is Via -> copy(isLocked = !isLocked)
        else -> this
    }

    private companion object {
        const val ODD_TEXT = " Ünusual: \"x\" #1 - {a: 'b'}, \\t~{c}"
        const val SUM_LENGTH = 16
        const val ROUNDS = 40
        const val MOST_EDITS = 6
        const val EDITS = 7
        const val FAR = 40_000_000

        /** The check sums of the board file and of its copper. They change only when the format does. */
        val SUMS = mapOf(
            "issue25580" to "7145a5ec88de271b cc409a82663823bb",
            "zone_filler" to "fb9ce2f51f4b0acb f0496cffa6229b71",
            "issue1358" to "37087cd3ba17234b 9990e4ed936b1124",
        )
    }
}
