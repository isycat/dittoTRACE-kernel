package dittotrace.bench

import dittotrace.board.Board
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.board.format.BoardContents
import dittotrace.board.format.BoardShelves
import dittotrace.board.format.FootprintShelf
import dittotrace.board.format.OpenedFile
import dittotrace.board.format.readBoardFiles
import dittotrace.board.format.writeBoardFiles
import dittotrace.drawing.format.FileShelf
import dittotrace.model.Bytes
import dittotrace.packing.Zip
import dittotrace.packing.ZipEntry

/** A board as the files of dittoTRACE's own format. */
private class OwnFiles(val board: Board, val shelves: BoardShelves) {
    val files = writeBoardFiles(BoardContents(board), NAME, shelves)
    private val footprints = shelves.footprints.toByteArrays()
    private val others = shelves.files.toByteArrays()

    fun open(copper: ByteArray? = files.copper) = readBoardFiles(files.board, NAME, shelvesOf(footprints, others), copper)

    /** All of these in one file. */
    fun packed(): ByteArray = Zip.write(
        listOf(ZipEntry(NAME, files.board), ZipEntry(COPPER, files.copper)) + footprints.map { ZipEntry(it.key, it.value) } +
            others.map { ZipEntry(FILES + it.key, it.value) },
    )

    companion object {
        const val NAME = "main"
        private const val COPPER = "copper"
        private const val FILES = "files/"

        private fun shelvesOf(footprints: Map<String, ByteArray>, others: Map<String, ByteArray>) =
            BoardShelves(FootprintShelf.of(footprints), FileShelf(others.mapValues { Bytes(it.value) }))

        fun open(packed: ByteArray): OpenedFile {
            val files = Zip.read(packed).associateTo(HashMap()) { it.name to it.bytes }
            val board = checkNotNull(files.remove(NAME))
            val copper = files.remove(COPPER)
            val (others, footprints) = files.entries.partition { it.key.startsWith(FILES) }
            val shelves = shelvesOf(footprints.associate { it.toPair() }, others.associate { it.key.removePrefix(FILES) to it.value })
            return readBoardFiles(board, NAME, shelves, copper)
        }

        fun of(board: Board) = OwnFiles(board, BoardShelves().updated(mapOf(NAME to board)))
    }
}

/** Opening and saving with dittoTRACE's own format, and with KiCad's for a board with the same in it. */
internal fun ownFormatCases(design: Design): List<Case> {
    val board by lazy { design.board() }
    return listOf(
        Case("board open of the same") {
            val same = OwnFiles.of(board).open().board
            val bytes = writeBoard(same);
            { readBoard(bytes) }
        },
        Case("board save of the same") {
            val same = OwnFiles.of(board).open().board;
            { writeBoard(same) }
        },
        Case("board open from one file") {
            val packed = Zip.write(listOf(ZipEntry("board", writeBoard(OwnFiles.of(board).open().board))));
            { readBoard(Zip.read(packed).single().bytes) }
        },
        Case("board save to one file") {
            val same = OwnFiles.of(board).open().board;
            { Zip.write(listOf(ZipEntry("board", writeBoard(same)))) }
        },
        Case("own board open from one file") {
            val packed = OwnFiles.of(board).packed();
            { OwnFiles.open(packed).also { check(it.hasCopper) } }
        },
        Case("own board save to one file") {
            val opened = OwnFiles.of(board).open();
            { OwnFiles(opened.board, opened.shelves.updated(mapOf(OwnFiles.NAME to opened.board))).packed() }
        },
        Case("own board open") {
            val files = OwnFiles.of(board);
            { files.open().also { check(it.hasCopper) } }
        },
        Case("own board open without copper") {
            val files = OwnFiles.of(board);
            { files.open(null) }
        },
        Case("own board first save") { { OwnFiles.of(board) } },
        Case("own board save") {
            val opened = OwnFiles.of(board).open();
            { OwnFiles(opened.board, opened.shelves.updated(mapOf(OwnFiles.NAME to opened.board))) }
        },
    )
}
