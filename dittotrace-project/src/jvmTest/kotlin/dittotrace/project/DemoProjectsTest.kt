package dittotrace.project

import dittotrace.testkit.kicadDirectory
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Opens KiCad's demo projects from their directories. */
class DemoProjectsTest {
    private class Folder(private val root: File) : ProjectDirectory {
        override fun read(path: String): ByteArray? = File(root, path).takeIf { it.isFile }?.readBytes()

        override fun list(path: String): List<String> =
            File(root, path).listFiles().orEmpty().map { if (it.isDirectory) it.name + "/" else it.name }
    }

    @Test
    fun everyDemoIsTheSameAsDirectoryAndAsFile() {
        val projects = File("$kicadDirectory/demos").walk().filter { it.extension == "kicad_pro" }.sorted().toList()
        assertTrue(projects.size > 20)
        for (file in projects) {
            val opened = openProject(Folder(file.parentFile), file.name)
            for ((path, bytes) in opened.project.files) assertContentEquals(File(file.parentFile, path).readBytes(), bytes, path)
            assertEquals(MISSING[file.nameWithoutExtension].orEmpty(), opened.missing, file.name)
            assertEquals(emptyList(), opened.outside.filter { ".kicad_" in it }, file.name)
            val packed = opened.project.toFile()
            val back = Project.read(packed)
            assertSameFiles(opened.project.toDirectory(), back.toDirectory())
            val again = openProject(MemoryDirectory(back.toDirectory()), ProjectHead.FILE)
            assertSameFiles(back.toDirectory(), again.project.toDirectory())
            assertEquals(emptyList(), again.others, file.name)
        }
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
