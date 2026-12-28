package dittotrace.files

import dittotrace.model.Bytes
import dittotrace.model.EmbeddedFile
import dittotrace.model.EmbeddedFiles
import dittotrace.packing.PackingError
import dittotrace.packing.Zstd
import dittotrace.packing.firstMurmurHash
import dittotrace.packing.murmurHash
import dittotrace.packing.sha256

/** The checksum that embedded files have. */
fun embeddedChecksum(content: ByteArray): String = murmurHash(content, SEED)

/** Packs the [content] of a file called [name] to be embedded. */
fun embeddedFile(name: String, content: ByteArray, kind: EmbeddedFile.Kind = embeddedKind(name)): EmbeddedFile =
    EmbeddedFile(name, kind, Bytes(Zstd.pack(content)), embeddedChecksum(content))

/** The content of the file, or null where it is damaged or not what its checksum says. */
fun EmbeddedFile.unpacked(): ByteArray? {
    val content = try {
        Zstd.unpack(compressed.array)
    } catch (_: PackingError) {
        return null
    }
    val isRight = when (checksum) {
        embeddedChecksum(content) -> true
        else -> if (checksum.length == SHA_DIGITS) checksum == sha256(content) else checksum == firstMurmurHash(content, SEED)
    }
    return content.takeIf { isRight }
}

/** This with [file] in the place of any other of its name. A font that is already there by another name is not added again. */
fun EmbeddedFiles.with(file: EmbeddedFile): EmbeddedFiles {
    val isKnown =
        file.kind == EmbeddedFile.Kind.FONT && file.name !in files &&
            files.values.any { it.kind == file.kind && it.checksum == file.checksum }
    return if (isKnown) this else copy(files = files + (file.name to file))
}

/** What kind of file one called [name] is taken for. */
fun embeddedKind(name: String): EmbeddedFile.Kind = when (name.substringAfterLast('.', "").lowercase()) {
    "stp", "stpz", "step", "wrl", "wrz" -> EmbeddedFile.Kind.MODEL
    "woff", "woff2", "ttf", "otf" -> EmbeddedFile.Kind.FONT
    "pdf" -> EmbeddedFile.Kind.DATASHEET
    "kicad_wks" -> EmbeddedFile.Kind.WORKSHEET
    else -> EmbeddedFile.Kind.OTHER
}

private const val SEED = -0x5445DCBB
private const val SHA_DIGITS = 64
