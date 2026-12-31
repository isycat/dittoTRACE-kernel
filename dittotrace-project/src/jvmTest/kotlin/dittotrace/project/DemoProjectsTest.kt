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
            assertEquals(emptyList(), opened.missing + opened.outside, file.name)
            val packed = opened.project.toFile()
            val back = Project.read(packed)
            assertSameFiles(opened.project.toDirectory(), back.toDirectory())
            val again = openProject(MemoryDirectory(back.toDirectory()), ProjectHead.FILE)
            assertSameFiles(back.toDirectory(), again.project.toDirectory())
            assertEquals(emptyList(), again.others, file.name)
        }
    }
}
