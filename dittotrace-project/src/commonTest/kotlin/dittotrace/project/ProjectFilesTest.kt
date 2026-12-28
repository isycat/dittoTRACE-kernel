package dittotrace.project

import dittotrace.files.Json
import dittotrace.packing.Zip
import dittotrace.packing.ZipEntry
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
    fun aProjectHasTheFilesThatItsFilesName() {
        val opened = openProject(full, "amp.kicad_pro")
        val files = listOf(
            "T.pretty/R_0603.kicad_mod",
            "amp.kicad_dru",
            "amp.kicad_pcb",
            "amp.kicad_pro",
            "amp.kicad_sch",
            "docs/R1.pdf",
            "fp-lib-table",
            "frames/a4.kicad_wks",
            "models/R.step",
            "models/R.wrl",
            "sheets/deep.kicad_sch",
            "sheets/power.kicad_sch",
            "spice/more.lib",
            "spice/r.lib",
        )
        assertEquals(files, opened.project.files.keys.sorted())
        assertEquals(listOf("amp.step", "docs/notes.txt", "gerbers/", "models/C.step", "other.kicad_pro"), opened.others)
        assertEquals(listOf("../shared/S.pretty"), opened.outside)
        assertEquals(emptyList(), opened.missing)
        assertEquals(3, checkNotNull(opened.project.loadSchematic()).schematic.files.size)
    }

    @Test
    fun aProjectIsTheSameAsDirectoryAndAsFile() {
        val project = openProject(full, "amp.kicad_pro").project.withNewBoard("Pocket size")
        val saved = project.toDirectory()
        val file = project.toFile()
        assertTrue(Project.isProject(file))
        assertSameFiles(saved, Project.read(file).toDirectory())
        val reopened = openProject(MemoryDirectory(saved), ProjectHead.FILE)
        assertSameFiles(saved, reopened.project.toDirectory())
        assertContentEquals(file, reopened.project.toFile())
        assertEquals(emptyList(), reopened.others)
        assertEquals(project.head, reopened.project.head)
    }

    @Test
    fun attachedFilesComeAlong() {
        val opened = openProject(full, "amp.kicad_pro").project
        val project = opened.withFile("docs/notes.txt", "remember".encodeToByteArray()).withAttached(listOf("docs/notes.txt"))
        val reopened = openProject(MemoryDirectory(project.toDirectory()), ProjectHead.FILE)
        assertTrue("docs/notes.txt" in reopened.project.files)
        assertEquals(setOf("docs/notes.txt"), opened.noLongerIn(project))
        val without = MemoryDirectory(project.toDirectory() - "docs/notes.txt")
        assertEquals(listOf("docs/notes.txt"), openProject(without, ProjectHead.FILE).missing)
    }

    @Test
    fun whatIsNotThereIsReported() {
        val library = "(lib (name \"A\") (type \"KiCad\") (uri \"\${KIPRJMOD}/A.pretty\") (options \"\") (descr \"\"))"
        val table = "(fp_lib_table (version 7) $library)"
        val models = listOf("\${KIPRJMOD}/B.step", "C:/parts/C.wrl", "/parts/D.step", "\${KICAD9_3DMODEL_DIR}/E.wrl")
        val footprint = "(footprint \"F\" (layer \"F.Cu\") (at 0 0) ${models.joinToString("") { "(model \"$it\")" }})"
        val board = EMPTY_BOARD.trimEnd().removeSuffix(")") + footprint + ")"
        val settings = SETTINGS.replace("\"schematic\": {", "\"schematic\": {\"page_layout_descr_file\": \"\${KIPRJMOD}/a4.kicad_wks\", ")
        val opened = openProject(directory("amp.kicad_pro" to settings, "amp.kicad_pcb" to board, "fp-lib-table" to table), "amp.kicad_pro")
        assertEquals(listOf("A.pretty", "B.step"), opened.missing)
        assertEquals(listOf("/parts/D.step", "C:/parts/C.wrl"), opened.outside)
    }

    @Test
    fun theProjectOfADirectoryIsFound() {
        assertEquals(listOf("amp.kicad_pro", "other.kicad_pro"), projectsIn(full))
        val head = amp().head.toFile().decodeToString()
        val whole = MemoryDirectory(mapOf("amp.dittotrace" to amp().toFile(), "amp.kicad_pro" to ByteArray(0)))
        assertEquals(listOf("amp.kicad_pro"), projectsIn(whole))
        assertEquals(listOf("amp.dittotrace"), projectsIn(directory("amp.dittotrace" to head, "amp.kicad_pro" to "{}")))
        assertEquals(
            listOf(ProjectHead.FILE),
            projectsIn(directory("a.dittotrace" to head, ProjectHead.FILE to head, "b.dittotrace" to "text")),
        )
        assertFailsWith<ProjectError> { openProject(full, "none.kicad_pro") }
    }

    @Test
    fun whatANewerVersionSaysOfAProjectIsKept() {
        val text = """{"format": "dittoTRACE project", "version": 1, "name": "amp", "settings": "amp.kicad_pro", "simulation": {"steps": 5},
            "boards": [{"file": "amp.kicad_pcb", "name": "Amp", "panel": [2, 3], "locked": true, "variant": "Small", "left_out": ["/${id(
            1,
        )}"]}]}"""
        val head = ProjectHead.parse(text.encodeToByteArray())
        assertEquals(Json.parse(text), Json.parse(head.toFile().decodeToString()))
        assertEquals(head, ProjectHead.parse(head.toFile()))
        assertFailsWith<ProjectError> { ProjectHead.parse(text.replace("\"version\": 1", "\"version\": 2").encodeToByteArray()) }
        assertFailsWith<ProjectError> { ProjectHead.parse(text.replace("amp.kicad_pcb", "../amp.kicad_pcb").encodeToByteArray()) }
    }

    @Test
    fun filesThatLeadElsewhereAreRefused() {
        val outside = listOf("../a", "/a", "a//b", "a/../b", "C:/a", "a\\b", "")
        val refused = outside + listOf(".git/hooks/x", "a/.GIT/config", "nul.txt", "a.", "a ", "a\nb")
        for (path in refused) assertFalse(isSafePath(path), path)
        for (path in listOf("a", "a b/ü.step", ".config", "a..b", "console", "sym-lib-table")) assertTrue(isSafePath(path), path)
        val head = ZipEntry(ProjectHead.FILE, amp().head.toFile())
        assertFailsWith<ProjectError> { Project.read(Zip.write(listOf(head, ZipEntry("../../evil", ByteArray(1))))) }
        assertFailsWith<ProjectError> { Project.read(Zip.write(listOf(head, ZipEntry("a", ByteArray(1)), ZipEntry("A", ByteArray(1))))) }
        assertFailsWith<ProjectError> { Project.read(Zip.write(listOf(ZipEntry("a", ByteArray(1))))) }
        assertFailsWith<ProjectError> { Project.read(amp().toFile().let { it.copyOf(it.size - 30) }) }
    }

    @Test
    fun aProjectCanStartEmpty() {
        val schematic = checkNotNull(amp().loadSchematic()).schematic
        val project = Project.empty("Amp").withSchematic(schematic).withNewBoard("Main").withNewBoard("Second")
        assertEquals("amp.kicad_sch", project.head.schematic)
        assertEquals(listOf("amp.kicad_pcb", "second.kicad_pcb"), project.head.boards.map { it.file })
        assertEquals("Tiny parts", project.loadSchematic()?.schematic?.settings?.variants?.get("Small"))
        val power = project.settings().list("net_settings.classes").filterIsInstance<Json.Object>().last()
        assertEquals("1.0", (power["track_width"] as Json.Number).text)
        assertSameFiles(project.toDirectory(), Project.read(project.toFile()).toDirectory())
    }

    @Test
    fun aSchematicIsSavedWithoutSheetsThatAreGone() {
        val project = openProject(full, "amp.kicad_pro").project
        val before = checkNotNull(project.loadSchematic()).schematic
        val saved = project.withSchematic(checkNotNull(amp().loadSchematic()).schematic, before)
        assertEquals(listOf("amp.kicad_sch"), saved.files.keys.filter { it.endsWith(".kicad_sch") })
        assertContentEquals(project.files["amp.kicad_pcb"], saved.files["amp.kicad_pcb"])
    }
}
