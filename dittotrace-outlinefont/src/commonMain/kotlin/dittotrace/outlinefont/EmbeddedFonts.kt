package dittotrace.outlinefont

import dittotrace.drawing.FontSource
import dittotrace.files.unpacked
import dittotrace.model.EmbeddedFile
import dittotrace.model.EmbeddedFiles

/** The fonts among the files that a design carries with it, and [others] for those that it does not. */
fun EmbeddedFiles.fonts(others: FontSource = FontSource.NONE): FontSource {
    val faces = files.values.filter { it.kind == EmbeddedFile.Kind.FONT }.flatMap { file -> file.unpacked()?.let(FontFace::read).orEmpty() }
    if (faces.isEmpty()) return others
    val own = FontLibrary(faces)
    return FontSource { name, isBold, isItalic -> own.find(name, isBold, isItalic) ?: others.find(name, isBold, isItalic) }
}
