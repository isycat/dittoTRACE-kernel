package dittotrace.project

import dittotrace.files.Json
import dittotrace.files.KicadFormat
import dittotrace.files.format
import dittotrace.files.netClasses
import dittotrace.files.toJson
import dittotrace.nets.EqualLengths
import dittotrace.nets.EqualLengths.Limit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How equally long the nets of a class are, in the files of a project and in those for KiCad. */
class EqualLengthsKeptTest {
    private val equal = EqualLengths(Limit(250_000, 3_000_000, isOn = true), followsChains = false)

    private fun Project.classes() = netClasses(boardSettings(head.boards.first())["net_settings"] as Json.Object)

    private fun Project.withEqual(equal: EqualLengths): Project {
        val board = head.boards.first()
        val classes = classes().let { it.copy(classes = it.classes.mapValues { (_, group) -> group.copy(equalLengths = equal) }) }
        return withBoardSettings(board, boardSettings(board).with("net_settings", classes.toJson()))
    }

    @Test
    fun eachBoardHasItsOwn() {
        val project = amp().withEqual(equal)
        val again = openProject(MemoryDirectory(project.toDirectory())).project
        assertEquals(equal, again.classes().classes.getValue("Power").equalLengths)
        assertTrue("equal" !in project.head.settings.toString())
        val file = project.toDirectory().getValue(project.head.boards.first().file).decodeToString()
        assertTrue(file.startsWith("format: dittotrace\nversion: 3\n"), file.take(60))
        assertTrue("version: 1\n" in amp().let { it.toDirectory().getValue(it.head.boards.first().file) }.decodeToString())
    }

    @Test
    fun kicadGetsARuleAndGivesItBack() {
        val project = amp().withEqual(equal)
        for (format in listOf(KicadFormat.KICAD_10, KicadFormat.KICAD_11)) {
            val files = project.toKicad(format).files
            val rules = files.getValue("amp.kicad_dru").decodeToString()
            assertTrue("(condition \"A.hasNetclass('Power')\")\n\t(constraint skew (max 0.25mm))" in rules, rules)
            // KiCad leaves out what it doesn't know when it saves the settings.
            val settings = Json.parse(files.getValue("amp.kicad_pro").decodeToString()) as Json.Object
            val plain = settings.with("net_settings", project.withEqual(EqualLengths.NONE).classes().toJson()).format()
            for (saved in listOf(files, files + ("amp.kicad_pro" to plain.encodeToByteArray()))) {
                val back = importKicadProject(MemoryDirectory(saved), "amp.kicad_pro").project
                assertEquals(equal, back.classes().classes.getValue("Power").equalLengths)
                assertEquals("(version 1)", assertNotNull(back.boardRules(back.head.boards.first())).trim())
            }
        }
        assertNull(amp().toKicad().files["amp.kicad_dru"])
    }
}
