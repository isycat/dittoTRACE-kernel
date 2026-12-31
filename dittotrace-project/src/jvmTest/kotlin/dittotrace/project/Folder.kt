package dittotrace.project

import dittotrace.testkit.kicadDirectory
import java.io.File

internal class Folder(private val root: File) : ProjectDirectory {
    override fun read(path: String): ByteArray? = File(root, path).takeIf { it.isFile }?.readBytes()

    override fun list(path: String): List<String> =
        File(root, path).listFiles().orEmpty().map { if (it.isDirectory) it.name + "/" else it.name }
}

/** The project files of KiCad's demos. */
internal val DEMOS: List<File> = File("$kicadDirectory/demos").walk().filter { it.extension == "kicad_pro" }.sorted().toList()
