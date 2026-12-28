package dittotrace.project

import dittotrace.testkit.kicadDirectory
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Opens KiCad's demo projects from their directories. */
class DemoProjectsTest {
    private class Folder(private val root: File) : ProjectDirectory {
        override fun read(path: String): ByteArray? = File(root, path).takeIf { it.isFile }?.readBytes()

        override fun list(path: String): List<String> =
            File(root, path).listFiles().orEmpty().map { if (it.isDirectory) it.name + "/" else it.name }
    }

    private val projects = File("$kicadDirectory/demos").walk().filter { it.extension == "kicad_pro" }.sorted().toList()

    @Test
    fun everyDemoIsTheSameAsDirectoryAndAsFile() {
        assertTrue(projects.size > 20)
        for (file in projects) {
            val name = file.nameWithoutExtension
            val imported = importKicadProject(Folder(file.parentFile), file.name)
            assertEquals(MISSING[name].orEmpty(), imported.missing, name)
            assertEquals(emptyList(), imported.outside.filter { ".kicad_" in it }, name)
            assertEquals(emptyList(), imported.notCarried.filter { "is also in the project" !in it.what }, name)
            val project = imported.project
            val back = Project.read(project.toFile())
            assertSameFiles(project.toDirectory(), back.toDirectory())
            val again = openProject(MemoryDirectory(back.toDirectory()))
            assertSameFiles(back.toDirectory(), again.project.toDirectory())
            assertEquals(emptyList(), again.others, name)
            assertSameFiles(back.toDirectory(), saved(again.project).toDirectory())
            val exported = again.project.toKicad()
            assertEquals(emptyList(), exported.notCarried, name)
            val returned = importKicadProject(MemoryDirectory(exported.files), "$name.kicad_pro")
            assertEquals(emptyList(), returned.notCarried + returned.others, name)
            assertSameFiles(back.toDirectory(), returned.project.toDirectory())
        }
    }

    /** The [project] after all that is in it was opened and saved. */
    private fun saved(project: Project): Project {
        val schematic = project.loadSchematic()
        val all = if (schematic == null) project else project.withSchematic(schematic)
        return all.withBoards(all.head.boards.associateWith(all::readBoard))
    }

    private companion object {
        const val NORDIC = "lib/nordic-lib-kicad"

        /** What demos name in their own directory, but come without. */
        val MISSING = mapOf(
            "CM5_MINIMA_3" to listOf("CM5IO.3dshapes/5033981892.stp"),
            "RoyalBlue54L-Feather" to listOf(
                "lib/hlord2000-kicad-libraries/symbols/hlord2000-Device.kicad_sym",
                "lib/marbastlib/footprints/marbastlib-various.pretty",
                "$NORDIC/footprints/nordic-lib-kicad-nrf54-modules.pretty",
                "$NORDIC/symbols/nordic-lib-kicad-npm.kicad_sym",
                "$NORDIC/symbols/nordic-lib-kicad-nrf52.kicad_sym",
                "$NORDIC/symbols/nordic-lib-kicad-nrf54-modules.kicad_sym",
            ),
            "smps-com" to listOf("PWM_Library.kicad_sym"),
            "tinytapeout-demo" to listOf("pico/Pico.wrl"),
            "vme-wren" to listOf("syms-export.kicad_sym"),
        )
    }
}
