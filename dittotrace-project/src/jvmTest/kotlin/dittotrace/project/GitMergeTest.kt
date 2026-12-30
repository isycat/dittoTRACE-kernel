package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.TrackSegment
import dittotrace.board.checks.BoardReport
import dittotrace.board.checks.BoardSurroundings
import dittotrace.board.rules.BoardCheck
import dittotrace.board.sync.Question
import dittotrace.board.sync.changes
import dittotrace.files.usualDrawingSheet
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.Label
import dittotrace.schematic.Symbol
import dittotrace.schematic.mapItems
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Two people change a project, and Git joins what they did. */
class GitMergeTest {
    /** What Git made of two versions: the [files], and which of them it left in [conflict]. */
    private class Merge(val files: Map<String, ByteArray>, val conflict: List<String>) {
        fun opened(): Project = openProject(MemoryDirectory(files)).project

        fun board(): Board = opened().let { it.readBoard(it.head.boards.single()) }

        /** This where a person has solved every conflict by keeping both sides. */
        fun withBothSides(): Merge = Merge(
            files.mapValues { (path, bytes) ->
                if (path !in conflict) return@mapValues bytes
                bytes.decodeToString().lines().filterNot { line -> MARKS.any(line::startsWith) }.joinToString("\n").encodeToByteArray()
            },
            emptyList(),
        )
    }

    /** Joins [ours] and [theirs], which both started from [base], in a repository of their own. */
    private fun merge(base: Project, ours: Project, theirs: Project): Merge {
        val folder = Files.createTempDirectory("dittotrace-merge").toFile()
        try {
            fun git(vararg words: String): Pair<Int, String> {
                val process = ProcessBuilder(GIT + words).directory(folder).redirectErrorStream(true).start()
                val text = process.inputStream.readBytes().decodeToString()
                assertTrue(process.waitFor(1, TimeUnit.MINUTES), text)
                return process.exitValue() to text
            }

            fun commit(project: Project) {
                folder.listFiles().orEmpty().filter { it.name != ".git" }.forEach { it.deleteRecursively() }
                for ((path, bytes) in project.toDirectory()) File(folder, path).also { it.parentFile.mkdirs() }.writeBytes(bytes)
                git("add", "-A")
                git("commit", "-q", "-m", "change").let { (code, text) -> assertEquals(0, code, text) }
            }
            git("init", "-q", "-b", "ours")
            commit(base)
            git("branch", "theirs")
            commit(ours)
            git("checkout", "-q", "theirs")
            commit(theirs)
            git("checkout", "-q", "ours")
            git("merge", "-q", "theirs")
            val conflict = git("diff", "--name-only", "--diff-filter=U").second.lines().filter { it.isNotEmpty() }
            val files = folder.walk().onEnter { it.name != ".git" }.filter { it.isFile }
            return Merge(files.associate { it.relativeTo(folder).invariantSeparatorsPath to it.readBytes() }, conflict)
        } finally {
            folder.deleteRecursively()
        }
    }

    /** This with a board where each net has a track, and the resistors stand apart. */
    private fun start(): Project = amp().updated().edited { board ->
        board.edited {
            board.items.forEach { handle, item ->
                if (item is Footprint) set(handle, item.movedTo(Point(0, item.reference.drop(1).toInt() * 10 * MM)))
            }
            NETS.forEachIndexed { i, net -> add(track(board, net, 50 + 2 * i, 0)) }
        }
    }

    private fun Project.edited(change: (Board) -> Board): Project = head.boards.single().let { withBoard(it, change(readBoard(it))) }

    private fun Footprint.movedTo(at: Point): Footprint = copy(transform = transform.copy(offset = at))

    private fun Project.withParts(vararg references: String, change: (Footprint) -> Footprint): Project = edited { board ->
        board.edited {
            board.items.forEach { handle, item ->
                if (item is Footprint &&
                    item.reference in references
                ) {
                    set(handle, change(item))
                }
            }
        }
    }

    /** A track of a millimetre on the back, [x] and [y] millimetres from the corner. */
    private fun track(board: Board, net: String, x: Int, y: Int) = TrackSegment(
        Uuid(x.toLong(), y.toLong()),
        Point(x * MM, y * MM),
        Point(x * MM + MM, y * MM),
        MM / 4,
        Layer.BACK_COPPER,
        checkNotNull(board.nets.find(net)),
    )

    private fun Project.withTrack(net: String, x: Int, y: Int) = edited { board -> board.edited { add(track(board, net, x, y)) } }

    private fun Project.withValue(value: String): Project {
        val schematic = checkNotNull(loadSchematic())
        val path = schematic.files.keys.single()
        val sheet = schematic.files.getValue(path).mapItems { item ->
            if (item !is Symbol || item.instances.none { it.reference == "R1" }) return@mapItems item
            item.copy(fields = item.fields.map { if (it.name == "Value") it.withText(value) else it })
        }
        return withSchematic(schematic.withFile(path, sheet))
    }

    /** This with the labels called [old] in the schematic called [new]. */
    private fun Project.withLabels(old: String, new: String): Project {
        val schematic = checkNotNull(loadSchematic())
        val path = schematic.files.keys.single()
        val sheet = schematic.files.getValue(path).mapItems { item ->
            if (item is Label && item.text == old) item.copy(content = item.content.copy(text = new)) else item
        }
        return withSchematic(schematic.withFile(path, sheet))
    }

    private fun Board.places() = all<Footprint>().associate { it.reference to it.transform.offset }

    private fun Board.trackCount(net: String) = all<TrackSegment>().count { nets.name(it.net) == net }

    @Test
    fun changesOfDifferentThingsAreJoined() {
        val base = start()
        val ours = base.withParts("R1") { it.movedTo(Point(7 * MM, 0)) }.withTrack("IN", 60, 1)
        val theirs = base.withParts("R3") { it.movedTo(Point(9 * MM, 0)) }.withTrack("OUT", 60, 3).withValue("3k3")
        val merge = merge(base, ours, theirs)
        assertEquals(emptyList(), merge.conflict)
        val board = merge.board()
        assertEquals(mapOf("R1" to Point(7 * MM, 0), "R2" to Point(0, 20 * MM), "R3" to Point(9 * MM, 0)), board.places())
        assertEquals(listOf(1, 2, 1, 2), NETS.map { board.trackCount(it) })
        assertTrue("3k3" in merge.files.getValue("schematic/amp.dittotrace").decodeToString())
        assertEquals(emptyList(), merge.opened().let { it.warnings(it.head.boards.single()) })
    }

    @Test
    fun twoChangesOfOneThingAreAConflict() {
        val base = start()
        val sides = listOf(7, 8).map { x -> base.withParts("R2") { it.movedTo(Point(x * MM, 0)) } }
        val merge = merge(base, sides[0], sides[1])
        assertEquals(listOf(BOARD), merge.conflict)
        val fault = runCatching { merge.board() }.exceptionOrNull()
        assertTrue(fault is ProjectError && "were not merged" in fault.message.orEmpty(), "$fault")
    }

    @Test
    fun partsThatStandNextToEachOtherAreBothKept() {
        val base = start()
        fun with(reference: String, x: Int) = base.edited { board ->
            val part = board.all<Footprint>().first { it.reference == "R3" }
            val fields = part.fields.map { if (it.name == "Reference") it.withValue(reference) else it }
            board.edited {
                add(
                    part.copy(
                        id = Uuid(5, x.toLong()),
                        origin = part.origin.copy(path = path(x)),
                        fields = fields,
                    ).movedTo(Point(x * MM, 0)),
                )
            }
        }
        val merge = merge(base, with("R4", 40), with("R5", 50))
        assertEquals(listOf(BOARD), merge.conflict)
        assertEquals(setOf("R1", "R2", "R3", "R4", "R5"), merge.withBothSides().board().places().keys)
    }

    @Test
    fun netsThatMeetAreFoundByTheCheck() {
        val base = start()
        val merge = merge(base, base.withTrack("IN", 70, 7), base.withTrack("OUT", 70, 7))
        assertEquals(emptyList(), merge.conflict)
        val project = merge.opened()
        val opened = project.openBoard(project.head.boards.single(), StillWorld)
        val faults = BoardReport.of(opened.rules, BoardSurroundings(usualDrawingSheet())).violations
        assertEquals(
            1,
            faults.count {
                it.check == BoardCheck.TRACKS_CROSSING || it.check == BoardCheck.SHORT
            },
            "${faults.map { it.check }}",
        )
    }

    @Test
    fun footprintsThatChangeApartGetFilesOfTheirOwn() {
        val base = start()
        fun with(reference: String, height: Int) = base.withParts(reference) { it.copy(height = height) }
        val merge = merge(base, with("R1", MM), with("R3", 2 * MM))
        assertEquals(emptyList(), merge.conflict)
        assertEquals(mapOf("R1" to MM, "R2" to 0, "R3" to 2 * MM), merge.board().all<Footprint>().associate { it.reference to it.height })
    }

    @Test
    fun aFootprintThatBothChangeIsAConflict() {
        val base = start()
        fun with(height: Int) = base.withParts("R1", "R2", "R3") { it.copy(height = height) }
        val merge = merge(base, with(MM), with(2 * MM))
        assertEquals(base.files.keys.filter { it.startsWith("parts/footprints/") }.sorted(), merge.conflict.sorted())
    }

    @Test
    fun aTrackOnANetThatWasRenamedFollowsOrIsReported() {
        val base = start()
        fun renamed(name: String) = base.withLabels("OUT", name).updated()
        val theirs = base.withTrack("OUT", 60, 3)
        val inPlace = merge(base, renamed("PHONES"), theirs)
        assertEquals(emptyList(), inPlace.conflict)
        assertEquals(2, inPlace.board().trackCount("PHONES"))
        val project = merge(base, renamed("AUX"), theirs).withBothSides().opened()
        val board = project.head.boards.single()
        assertEquals(1, project.readBoard(board).trackCount("AUX"))
        assertTrue(project.warnings(board).any { "OUT" in it }, "${project.warnings(board)}")
        // The track that nothing leads to is asked about, and not lost.
        val update = project.updated(project.source(), FOOTPRINTS).getValue(board)
        assertEquals(listOf("OUT"), update.open.map { (it as Question.CopperLeft).net })
        assertEquals(2, update.board.trackCount("OUT"))
    }

    @Test
    fun aValueThatOneSideGaveTheBoardAndOneTheSchematicIsAsked() {
        val base = start()
        val onBoard = base.withParts("R1") { part ->
            part.copy(
                fields = part.fields.map {
                    if (it.name ==
                        "Value"
                    ) {
                        it.withValue("5k")
                    } else {
                        it
                    }
                },
            )
        }
        val merged = merge(base, onBoard, base.withValue("7k"))
        assertEquals(emptyList(), merged.conflict)
        val project = merged.opened()
        val update = project.updated(project.source(), FOOTPRINTS).values.single()
        val question = update.open.single() as Question.BothChanged
        assertEquals(listOf("1k", "7k", "5k"), listOf(question.before, question.schematic, question.board))
    }

    @Test
    fun bothSidesCanHaveUpdatedTheBoard() {
        val base = start()
        val changed = base.withValue("7k").updated()
        val merged = merge(base, changed.withTrack("IN", 60, 1), changed.withTrack("GND", 60, 9))
        assertEquals(emptyList(), merged.conflict)
        val project = merged.opened()
        val update = project.updated(project.source(), FOOTPRINTS).values.single()
        assertEquals(emptyList(), update.open)
        assertEquals(emptyList(), update.notes.changes())
    }

    private fun path(x: Int) = UuidPath(listOf(Uuid(6, x.toLong())))

    private companion object {
        const val MM = 1_000_000
        const val BOARD = "boards/amp.dittotrace"
        val NETS = listOf("GND", "IN", "MID", "OUT")
        val MARKS = listOf("<<<<<<<", "=======", ">>>>>>>")
        val GIT = listOf("user.name=test", "user.email=test@localhost", "core.autocrlf=false", "commit.gpgsign=false")
            .fold(listOf("git")) { words, setting -> words + "-c" + setting }
    }
}
