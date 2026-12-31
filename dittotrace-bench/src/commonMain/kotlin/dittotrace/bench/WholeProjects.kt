package dittotrace.bench

import dittotrace.board.Board
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.project.Project
import dittotrace.project.SavingStep
import dittotrace.project.importKicadProject
import dittotrace.project.openProject
import dittotrace.project.savingSteps
import dittotrace.project.toKicad
import dittotrace.project.withBoard
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.testkit.kicadDirectory

/** A project on the disk three times: as a directory, as one file, and as KiCad has it. */
private class ProjectOnDisk(private val design: Design, folder: String) {
    private val own = Disk("$folder/${design.name}")
    private val kicad = Disk("$folder/${design.name}-kicad")
    private val one = Disk(folder)
    private val name = design.boardPath.substringAfterLast('/').removeSuffix(".kicad_pcb")

    init {
        val source = Disk("$kicadDirectory/${design.boardPath.substringBeforeLast('/')}")
        val project = importKicadProject(source, "$name.kicad_pro").project
        own.writeAll(project.toDirectory())
        one.writeAll(mapOf(oneFile to project.toFile()))
        kicad.writeAll(project.toKicad().files)
    }

    private val oneFile get() = "${design.name}.dittotrace"

    private fun Project.opened(): Project = also {
        it.loadSchematic()
        it.head.boards.forEach(it::readBoard)
    }

    fun open(): Project = openProject(own).project.opened()

    fun openOne(): Project = Project.read(checkNotNull(one.read(oneFile))).opened()

    fun openKicad(): Board {
        checkNotNull(loadSchematicProject("$name.kicad_sch", kicad::read))
        return readBoard(checkNotNull(kicad.read("$name.kicad_pcb"))).value
    }

    fun save(before: Project, changed: Board): Int {
        val steps = before.withBoard(before.head.boards.first(), changed).savingSteps(before)
        for (step in steps) if (step is SavingStep.Write) own.write(step.path, step.content)
        return steps.size
    }

    fun saveOne(before: Project, changed: Board) = one.write(oneFile, before.withBoard(before.head.boards.first(), changed).toFile())

    fun saveKicad(changed: Board) = kicad.write("$name.kicad_pcb", writeBoard(changed))
}

/** Opening whole projects from files on the disk, with all sheets and boards, and saving them after a part was moved. */
internal fun projectCases(design: Design): List<Case> {
    val folder = "${temporaryFolder ?: return emptyList()}/dittotrace-bench"
    val files by lazy { ProjectOnDisk(design, folder) }

    fun saving(read: ProjectOnDisk.() -> Project, write: ProjectOnDisk.(Project, Board) -> Any): () -> () -> Any = {
        val project = files.read()
        val changed = project.readBoard(project.head.boards.first()).stepped();
        { files.write(project, changed) }
    }
    return listOf(
        Case("project open as KiCad's") { files.run { { openKicad() } } },
        Case("project open") { files.run { { open() } } },
        Case("project open from one file") { files.run { { openOne() } } },
        Case("project save as KiCad's") {
            val changed = files.openKicad().stepped();
            { files.saveKicad(changed) }
        },
        Case("project save", saving({ open() }) { project, board -> save(project, board) }),
        Case("project save to one file", saving({ openOne() }) { project, board -> saveOne(project, board) }),
    )
}
