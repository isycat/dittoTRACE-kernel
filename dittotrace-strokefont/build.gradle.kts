// KiCad's stroke font: the strokes of 65,487 characters from src/font/newstroke.txt, one line for each from the space on.
abstract class WriteGlyphs : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val font: RegularFileProperty

    @get:OutputDirectory
    abstract val target: DirectoryProperty

    @TaskAction
    fun write() {
        val pages = font.get().asFile.readLines().chunked(PAGE_SIZE)
        val text = StringBuilder("package dittotrace.strokefont\n\ninternal const val PAGE_SIZE: Int = $PAGE_SIZE\n\n")
        text.append("/** Each page holds the glyphs of $PAGE_SIZE characters, one line for each. */\n")
        text.append("internal val PAGES: Array<String> = arrayOf(\n")
        for (page in pages) text.append("    \"").append(page.joinToString("\\n") { it.replace("\\", "\\\\") }).append("\",\n")
        text.append(")\n")
        val file = target.file("dittotrace/strokefont/Pages.kt").get().asFile
        file.parentFile.mkdirs()
        file.writeText(text.toString())
    }

    private companion object {
        const val PAGE_SIZE = 256
    }
}

val writeGlyphs by tasks.registering(WriteGlyphs::class) {
    font = layout.projectDirectory.file("src/font/newstroke.txt")
    target = layout.buildDirectory.dir("generated/glyphs")
}

kotlin {
    sourceSets {
        commonMain { kotlin.srcDir(writeGlyphs.flatMap { it.target }) }
    }
}
