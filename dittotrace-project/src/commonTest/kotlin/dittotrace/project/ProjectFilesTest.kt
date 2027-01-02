package dittotrace.project

import dittotrace.board.Footprint
import dittotrace.board.files.readBoard
import dittotrace.board.sync.BoardScope
import dittotrace.model.UuidPath
import dittotrace.packing.Zip
import dittotrace.packing.ZipEntry
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Symbol
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProjectFilesTest {
    private val full = directory(
        "amp.kicad_pro" to SETTINGS.replace("\"schematic\": {", "\"schematic\": {\"page_layout_descr_file\": \"frames/a4.kicad_wks\", ")
            .replace("{\n  \"board\"", "{\n  \"pcbnew\": {\"last_paths\": {\"step\": \"amp.step\"}}, \"board\""),
        "amp.kicad_sch" to sheet(
            900,
            resistor(1, "R1", 100).replace("(instances", "(property \"Sim.Library\" \"spice/r.lib\" (at 0 0 0)) (instances") +
                "(sheet (at 10 10) (size 20 20) (uuid \"${id(5)}\") (property \"Sheetname\" \"power\" (at 0 0 0))" +
                "(property \"Sheetfile\" \"sheets/power.kicad_sch\" (at 0 0 0)))",
        ),
        "sheets/power.kicad_sch" to sheet(
            901,
            "(sheet (at 10 10) (size 20 20) (uuid \"${id(6)}\") (property \"Sheetname\" \"deep\" (at 0 0 0))" +
                "(property \"Sheetfile\" \"deep.kicad_sch\" (at 0 0 0)))",
        ),
        "sheets/deep.kicad_sch" to sheet(902, ""),
        "amp.kicad_pcb" to EMPTY_BOARD,
        "amp.kicad_dru" to "(version 1)",
        "amp.kicad_prl" to "{}",
        "amp.step" to "exported",
        "frames/a4.kicad_wks" to "(kicad_wks (version 20210606))",
        "fp-lib-table" to "(fp_lib_table (version 7) (lib (name \"T\") (type \"KiCad\") (uri \"\${KIPRJMOD}/T.pretty\") (options \"\") " +
            "(descr \"\")) (lib (name \"S\") (type \"KiCad\") (uri \"\${KIPRJMOD}/../shared/S.pretty\") (options \"\") (descr \"\")))",
        "T.pretty/R_0603.kicad_mod" to "(footprint \"R_0603\" (model \"\${KIPRJMOD}/Models/R.wrl\"))",
        "models/R.wrl" to "shown",
        "models/R.step" to "exported",
        "models/C.step" to "of no part",
        "docs/R1.pdf" to "how it works",
        "docs/notes.txt" to "remember",
        "spice/r.lib" to "* A resistor\n.include more.lib\n",
        "spice/more.lib" to "* More of it",
        "gerbers/amp-F_Cu.gbr" to "made from the board",
        "other.kicad_pro" to "{}",
        ".git/config" to "",
        "amp-backups/old.zip" to "",
    )

    @Test
    fun aNewProjectGoesOnlyWhereNothingElseIs() {
        fun takes(vararg paths: String) = canTakeProject(MemoryDirectory(paths.associateWith { ByteArray(0) }))
        assertTrue(takes())
        assertTrue(takes(".git/config", ".gitignore", ".gitattributes", "README.md", "LICENSE", "licence.txt", ".DS_Store"))
        assertFalse(takes(".git/config", "main.c"))
        assertFalse(takes("readme/first.txt"))
        assertFalse(takes(*Project.empty("amp").toDirectory().keys.toTypedArray()))
        assertFalse(takes("readme-tools.py"))
    }

    @Test
    fun aProjectHasTheFilesThatItsFilesName() {
        val opened = importKicadProject(full, "amp.kicad_pro")
        val files = listOf(
            "T.pretty/R_0603.kicad_mod",
            "boards/amp.dittotrace",
            "docs/R1.pdf",
            "frames/a4.kicad_wks",
            "models/R.step",
            "models/R.wrl",
            "schematic/amp.dittotrace",
            "schematic/sheets/deep.dittotrace",
            "schematic/sheets/power.dittotrace",
            "spice/more.lib",
            "spice/r.lib",
        )
        assertEquals(files, opened.project.files.keys.filter { !it.startsWith("parts/") && !it.startsWith(".cache/") }.sorted())
        assertEquals(listOf("amp.step", "docs/notes.txt", "gerbers/", "models/C.step", "other.kicad_pro"), opened.others)
        assertEquals(listOf("../shared/S.pretty"), opened.outside)
        assertEquals(emptyList(), opened.missing)
        assertEquals(3, opened.project.loadSchematic()?.files?.size)
    }

    @Test
    fun aProjectIsTheSameAsDirectoryAndAsFile() {
        val project = importKicadProject(full, "amp.kicad_pro").project.withNewBoard("Pocket size")
        val saved = project.toDirectory()
        val file = project.toFile()
        assertTrue(Project.isProject(file))
        assertSameFiles(saved, Project.read(file).toDirectory())
        val reopened = openProject(MemoryDirectory(saved))
        assertSameFiles(saved, reopened.project.toDirectory())
        assertContentEquals(file, reopened.project.toFile())
        assertEquals(emptyList(), reopened.others)
        assertEquals(Project.read(file).head.settings, reopened.project.head.settings)
        assertEquals(project.head.libraries, reopened.project.head.libraries)
    }

    @Test
    fun attachedFilesComeAlong() {
        val opened = importKicadProject(full, "amp.kicad_pro").project
        val project = opened.withFile("docs/notes.txt", "remember".encodeToByteArray())
        val reopened = openProject(MemoryDirectory(project.toDirectory()))
        assertTrue("docs/notes.txt" in reopened.project.files)
        val without = MemoryDirectory(project.toDirectory() - "docs/notes.txt" + ("docs/other.txt" to ByteArray(0)))
        val opened2 = openProject(without)
        assertEquals(listOf("docs/notes.txt"), opened2.missing)
        assertEquals(listOf("docs/other.txt"), opened2.others)
    }

    @Test
    fun savingWritesOnlyWhatChangedAndRemovesLast() {
        val project = amp().withNewBoard("Pocket").updated()
        fun Project.steps(before: Project?) = savingSteps(before).filter { it.path != SAVE_FILE && it.path != IGNORE_FILE }
        assertEquals(emptyList(), project.steps(Project.read(project.toFile())))
        val less = project.withoutBoard(project.head.boards.last())
        val steps = less.steps(project)
        assertEquals(listOf("project.dittotrace"), steps.filterIsInstance<SavingStep.Write>().map { it.path })
        assertEquals(SavingStep.Remove("boards/pocket.dittotrace"), steps.last())
        val first = project.steps(null).map { it.path }
        assertTrue(first.first().startsWith(".cache/") && first.last() == "project.dittotrace")
        assertTrue(first.indexOfLast { it.startsWith("parts/") } < first.indexOfFirst { it.startsWith("boards/") })
    }

    @Test
    fun whatIsNotThereIsReported() {
        val library = "(lib (name \"A\") (type \"KiCad\") (uri \"\${KIPRJMOD}/A.pretty\") (options \"\") (descr \"\"))"
        val table = "(fp_lib_table (version 7) $library)"
        val models = listOf("\${KIPRJMOD}/B.step", "C:/parts/C.wrl", "/parts/D.step", "\${KICAD9_3DMODEL_DIR}/E.wrl")
        val footprint = "(footprint \"F\" (layer \"F.Cu\") (at 0 0) ${models.joinToString("") { "(model \"$it\")" }})"
        val board = EMPTY_BOARD.trimEnd().removeSuffix(")") + footprint + ")"
        val settings = SETTINGS.replace("\"schematic\": {", "\"schematic\": {\"page_layout_descr_file\": \"\${KIPRJMOD}/a4.kicad_wks\", ")
        val opened =
            importKicadProject(directory("amp.kicad_pro" to settings, "amp.kicad_pcb" to board, "fp-lib-table" to table), "amp.kicad_pro")
        assertEquals(listOf("A.pretty", "B.step"), opened.missing)
        assertEquals(listOf("/parts/D.step", "C:/parts/C.wrl"), opened.outside)
    }

    @Test
    fun theProjectOfADirectoryIsFound() {
        assertEquals(listOf("amp.kicad_pro", "other.kicad_pro"), kicadProjectsIn(full))
        val head = amp().toDirectory().getValue(ProjectHead.FILE)
        assertTrue(isHeadFile(head))
        assertFalse(isHeadFile(amp().toFile()) || isHeadFile(ByteArray(0)) || isHeadFile("{}".encodeToByteArray()))
        assertFailsWith<ProjectError> { importKicadProject(full, "none.kicad_pro") }
        assertFailsWith<ProjectError> { openProject(full) }
    }

    @Test
    fun theProjectsOwnFileSaysWhatAllBoardsShare() {
        val small = BoardScope("Small", setOf(UuidPath.parse("/${id(1)}")))
        val project = amp().withNewBoard("Pocket", scope = small)
        val text = project.toDirectory().getValue(ProjectHead.FILE).decodeToString()
        val expected = """
            format: dittotrace
            version: 1
            kind: project
            name: amp
            schematic: schematic/amp.dittotrace
            boards:
              - name: amp
                file: boards/amp.dittotrace
              - name: Pocket
                file: boards/pocket.dittotrace
                variant: Small
                leaves out:
                  - /${id(1)}
            text variables:
              REV: A
        """.trimIndent()
        assertEquals(expected, text.lines().take(expected.lines().size).joinToString("\n"))
        assertEquals(project.head.boards, Project.read(project.toFile()).head.boards)
    }

    private fun faultOf(change: (Map<String, ByteArray>) -> Map<String, ByteArray>): String? = assertFailsWith<ProjectError> {
        val project = openProject(MemoryDirectory(change(amp().updated().toDirectory()))).project
        project.loadSchematic()
        project.head.boards.forEach(project::readBoard)
    }.message

    private fun Map<String, ByteArray>.changed(path: String, change: (String) -> String) =
        this + (path to change(getValue(path).decodeToString()).encodeToByteArray())

    @Test
    fun aBrokenFileIsNamedWithTheLine() {
        val head = ProjectHead.FILE
        val board = "boards/amp.dittotrace"
        val sheet = "schematic/amp.dittotrace"
        assertEquals(
            "$head, line 4: 'nmae' is not understood here",
            faultOf {
                it.changed(head) { text -> text.replace("name: amp\ns", "nmae: amp\ns") }
            },
        )
        assertEquals(
            "$head, line 2: A newer dittoTRACE made this file, and this one can't read it",
            faultOf {
                it.changed(head) { text -> text.replace("version: 1", "version: 9") }
            },
        )
        val merged =
            faultOf { it.changed(board) { text -> text.replace("kind: board\n", "kind: board\n<<<<<<< HEAD\n=======\n>>>>>>> x\n") } }
        assertEquals("$board, line 4: Two versions of the file were not merged", merged)
        assertEquals(
            "$sheet, line 3: There should be a sheet in this file, and not a board",
            faultOf {
                it.changed(sheet) { text -> text.replace("kind: sheet", "kind: board") }
            },
        )
        assertTrue(
            faultOf {
                it.changed(head) { text -> text.replace("boards/amp", "../amp") }
            }.orEmpty().startsWith("$head, line 8: '../amp"),
        )
        val part = amp().updated().files.keys.first { it.startsWith("parts/footprints/") }
        assertTrue(faultOf { it.changed(part) { "(footprint" } }.orEmpty().startsWith(part))
        assertTrue(faultOf { it - part }.orEmpty().startsWith(board))
    }

    @Test
    fun filesThatLeadElsewhereAreRefused() {
        val outside = listOf("../a", "/a", "a//b", "a/../b", "C:/a", "a\\b", "")
        val refused = outside + listOf(".git/hooks/x", "a/.GIT/config", "nul.txt", "a.", "a ", "a\nb")
        for (path in refused) assertFalse(isSafePath(path), path)
        for (path in listOf("a", "a b/ü.step", ".config", "a..b", "console", "sym-lib-table")) assertTrue(isSafePath(path), path)
        val head = ZipEntry(ProjectHead.FILE, amp().toDirectory().getValue(ProjectHead.FILE))
        assertFailsWith<ProjectError> { Project.read(Zip.write(listOf(head, ZipEntry("../../evil", ByteArray(1))))) }
        assertFailsWith<ProjectError> { Project.read(Zip.write(listOf(head, ZipEntry("a", ByteArray(1)), ZipEntry("A", ByteArray(1))))) }
        assertFailsWith<ProjectError> { Project.read(Zip.write(listOf(ZipEntry("a", ByteArray(1))))) }
        assertFailsWith<ProjectError> { Project.read(amp().toFile().let { it.copyOf(it.size - 30) }) }
    }

    @Test
    fun aProjectCanStartEmpty() {
        val schematic = checkNotNull(amp().loadSchematic())
        val project = Project.empty("Amp").withSchematic(schematic).withNewBoard("Main").withNewBoard("Second")
        assertEquals(listOf(ProjectSheet("schematic/amp.dittotrace")), project.head.sheets)
        assertEquals("Tiny parts", project.loadSchematic()?.settings?.variants?.get("Small"))
        assertSameFiles(project.toDirectory(), Project.read(project.toFile()).toDirectory())
    }

    @Test
    fun aSchematicIsSavedWithoutSheetsThatAreGone() {
        val project = importKicadProject(full, "amp.kicad_pro").project
        val saved = project.withSchematic(checkNotNull(amp().loadSchematic()))
        assertEquals(listOf("schematic/amp.dittotrace"), saved.files.keys.filter { it.startsWith("schematic/") })
        assertContentEquals(project.files["boards/amp.dittotrace"], saved.files["boards/amp.dittotrace"])
    }

    @Test
    fun boardsNameOnlyFilesOfSheetsThatTheProjectLacks() {
        fun Project.files() = readBoard(head.boards.single()).all<Footprint>().map { it.origin.sheetFile }.distinct()
        fun Project.text() = files.getValue("boards/amp.dittotrace").decodeToString()

        val project = amp().updated()
        assertEquals(listOf("amp.dittotrace"), project.files())
        assertFalse("file: amp.dittotrace" in project.text())
        assertEquals(listOf("amp.dittotrace"), Project.read(project.toFile()).files())
        val board = project.readBoard(project.head.boards.single())
        val alone = Project.empty("amp").withNewBoard("amp", board)
        assertTrue("file: amp.dittotrace" in alone.text())
        assertEquals(listOf("amp.dittotrace"), Project.read(alone.toFile()).files())
    }

    @Test
    fun aFileIsUnpackedOnlyWhenItIsAskedFor() {
        val content = "a model of a part, a model of a part".encodeToByteArray()
        val file = amp().withFile("parts/models/part.step", content).toFile()
        assertContentEquals(content, Project.read(file).files["parts/models/part.step"])
        // The sum of what is in the file stands 30 bytes before its name in the directory at the end.
        val name = "parts/models/part.step".encodeToByteArray()
        val at = (file.size - name.size downTo 0).first { i -> name.indices.all { file[i + it] == name[it] } }
        val damaged = file.copyOf().also { it[at - SUM_BEFORE_NAME] = (it[at - SUM_BEFORE_NAME] + 1).toByte() }
        val opened = Project.read(damaged)
        assertEquals(1, opened.loadSchematic()?.files?.size)
        val error = assertFailsWith<ProjectError> { opened.files["parts/models/part.step"] }
        assertTrue(error.message.orEmpty().startsWith("parts/models/part.step: The file is damaged"))
    }

    @Test
    fun partsThatLookTheSameShareAFootprint() {
        fun footprint(id: Int, line: String, turn: Int) = """(footprint "T:R" (layer "F.Cu") (uuid "${id(id)}") (at $id 0)
            (property "Reference" "R$id" (at 0 -2 0) (layer "F.SilkS")) (property "Value" "R" (at 0 2 0) (layer "F.Fab"))
            (fp_line $line (stroke (width 0.1) (type solid)) (layer "F.SilkS"))
            (fp_text user "${'$'}{REFERENCE}" (at 0 0 $turn) (layer "F.Fab") (effects (font (size 1 1) (thickness 0.15)))))"""

        fun files(vararg footprints: String): Int {
            val board = EMPTY_BOARD.dropLast(1) + footprints.joinToString("") + ")"
            val project = Project.empty("amp").withNewBoard("amp", readBoard(board.encodeToByteArray()).value)
            return project.files.keys.count { it.startsWith("parts/footprints/") }
        }
        val plain = footprint(1, "(start -1 0) (end 1 0)", 0)
        assertEquals(1, files(plain, footprint(2, "(start 1 0) (end -1 0)", 180)))
        assertEquals(2, files(plain, footprint(2, "(start -1 0) (end 1 0)", 90)))
        assertEquals(2, files(plain, footprint(2, "(start -1 0) (end 2 0)", 0)))
    }

    private companion object {
        const val SUM_BEFORE_NAME = 30
    }

    @Test
    fun symbolsOfKicad7KeepWhatTheirLibrarySaysOfThem() {
        val sheet = """(kicad_sch (version 20230121) (generator eeschema) (uuid ${id(1)}) (paper "A4")
            (lib_symbols (symbol "Device:D" (property "Reference" "D" (at 0 0 0)) (property "Value" "D" (at 0 0 0))
                (property "ki_description" "Diode" (at 0 0 0))))
            (symbol (lib_id "Device:D") (at 50 50 0) (unit 1) (uuid ${id(2)})
                (property "Reference" "D1" (at 50 48 0)) (property "Value" "D" (at 50 52 0))))"""
        val imported = importKicadProject(directory("a.kicad_pro" to "{}", "a.kicad_sch" to sheet), "a.kicad_pro")
        val symbol = checkNotNull(imported.project.loadSchematic()).files.values.single().items[0] as Symbol
        assertEquals("Diode", symbol.field(FieldKind.DESCRIPTION)?.text)
    }
}
