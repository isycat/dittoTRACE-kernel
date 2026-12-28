package dittotrace.project

import dittotrace.board.checks.BoardReport
import dittotrace.board.checks.BoardSurroundings
import dittotrace.board.project.OpenedBoard
import dittotrace.board.project.openBoard
import dittotrace.board.rules.BoardCheck
import dittotrace.files.Json
import dittotrace.files.usualDrawingSheet
import dittotrace.schematic.Schematic
import dittotrace.schematic.checks.SchematicChecks
import dittotrace.schematic.connectivity.Connectivity
import dittotrace.schematic.files.checkSettings
import dittotrace.schematic.files.loadSchematicProject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** A design has the same faults as KiCad's files, and as a project of dittoTRACE that was made of these and opened again. */
class SameChecksTest {
    /** Which of two items a fault is said of first, and so where it is, follows from the order they are in. */
    private fun inOrder(text: String) = text.split(' ').sorted().joinToString(" ")

    private fun reopened(file: File): Project = Project.read(importKicadProject(Folder(file.parentFile), file.name).project.toFile())

    private fun faults(opened: OpenedBoard): List<String> = BoardReport.of(opened.rules, BoardSurroundings(usualDrawingSheet())).violations
        .map {
            if (it.check in
                SAME
            ) {
                "copper on ${it.layer}"
            } else {
                "${it.check} ${it.severity} ${inOrder(it.text)} ${it.exclusion?.comment}"
            }
        }

    private fun faults(schematic: Schematic, settings: Json.Object, project: Project? = null): List<String> {
        val checks = checkSettings(settings).let { if (project == null) it else it.copy(exclusions = project.head.accepted) }
        val nets = Connectivity(StillWorld).update(schematic, "")
        return SchematicChecks(StillWorld).check(schematic, nets, checks, "")
            .map { "${it.check} ${inOrder(it.text)} ${it.exclusion?.comment}" }
    }

    private fun <T> assertSame(expected: List<T>, actual: List<T>, name: String) {
        val (gone, new) = expected.toMutableList() to ArrayList<T>()
        for (fault in actual) if (!gone.remove(fault)) new += fault
        assertEquals(Pair(emptyList<T>(), emptyList<T>()), gone.take(SHOWN) to new.take(SHOWN), "$name: ${expected.size} ${actual.size}")
    }

    @Test
    fun boardsHaveTheSameFaults() {
        for (file in files()) {
            val project = reopened(file)
            val board = project.head.boards.singleOrNull() ?: continue
            val name = file.nameWithoutExtension
            val before = checkNotNull(openBoard("$name.kicad_pcb", StillWorld, read = Folder(file.parentFile)::read))
            assertSame(faults(before), faults(project.openBoard(board, StillWorld)), name)
        }
    }

    @Test
    fun schematicsHaveTheSameFaults() {
        for (file in files()) {
            val project = reopened(file)
            val after = project.loadSchematic() ?: continue
            val name = file.nameWithoutExtension
            val before = checkNotNull(loadSchematicProject("$name.kicad_sch", Folder(file.parentFile)::read)).schematic
            val settings = checkNotNull(settingsIn(file.readBytes()))
            assertSame(faults(before, settings), faults(after, project.head.settings, project), name)
        }
    }

    private companion object {
        const val SHOWN = 10

        /** Of items without a net that are on each other, the first decides which of these it is. */
        val SAME = setOf(BoardCheck.SHORT, BoardCheck.CLEARANCE)

        /** The projects to check: KiCad's demos, or that at the path in the environment. */
        fun files(): List<File> = System.getenv("DITTOTRACE_PROJECT")?.let { listOf(File(it)) } ?: DEMOS
    }
}
