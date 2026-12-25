package dittotrace.files

import dittotrace.model.Bytes
import dittotrace.model.EmbeddedFile
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.Token
import dittotrace.syntax.list

private val KINDS = EmbeddedFile.Kind.entries.associateBy { Word.valueOf(it.name) }

/** Reads the files embedded in a design. Their contents are left compressed. */
fun KicadReader.embeddedFiles(): Map<String, EmbeddedFile> {
    val files = linkedMapOf<String, EmbeddedFile>()
    knowBars(true)
    lists {
        if (it != Word.FILE) unexpected()
        val file = embeddedFile()
        files[file.name] = file
    }
    return files
}

private fun KicadReader.embeddedFile(): EmbeddedFile {
    var name: String? = null
    var kind = EmbeddedFile.Kind.OTHER
    var content = ByteArray(0)
    var checksum = ""
    lists {
        when (it) {
            Word.NAME -> {
                name = anyText()
                close()
            }
            Word.TYPE -> {
                kind = oneOf(KINDS)
                close()
            }
            Word.DATA -> if (next() == Token.BAR) {
                content = barredBase64()
                close()
            } else if (token != Token.CLOSE) {
                unexpected()
            }
            Word.CHECKSUM -> {
                checksum = anyText()
                close()
            }
            else -> unexpected()
        }
    }
    return EmbeddedFile(name ?: fail("a file without a name"), kind, Bytes(content), checksum)
}

/** Writes [files]. With [withContent] those that have none are left out. */
fun SyntaxWriter.embeddedFiles(files: Map<String, EmbeddedFile>, withContent: Boolean = true) {
    val kept = files.values.filter { !withContent || it.compressed.size > 0 }.sortedBy { it.name }
    if (kept.isEmpty()) return
    list("embedded_files") {
        for (file in kept) {
            list("file") {
                text("name", file.name)
                list("type") { word(file.kind.name.lowercase()) }
                if (withContent) list("data") { barred(base64Lines(file.compressed.array)) }
                text("checksum", file.checksum)
            }
        }
    }
}

private fun SyntaxWriter.barred(lines: List<String>) = lines.forEachIndexed { i, line ->
    word((if (i == 0) "|" else "") + line + if (i == lines.lastIndex) "|" else "")
}

/** Writes [content] in base 64, as lines that are each a text of their own. */
fun SyntaxWriter.quotedBase64(content: ByteArray): Unit = base64Lines(content).forEach { string(it) }
