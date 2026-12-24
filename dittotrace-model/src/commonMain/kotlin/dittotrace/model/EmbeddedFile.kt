package dittotrace.model

/** A file kept inside a design. [compressed] is its content in the zstd format, and [checksum] that of the content itself. */
data class EmbeddedFile(val name: String, val kind: Kind, val compressed: Bytes, val checksum: String) {
    enum class Kind { FONT, MODEL, WORKSHEET, DATASHEET, OTHER }
}

/** The files a design or a part of a library carries with it. */
data class EmbeddedFiles(val files: Map<String, EmbeddedFile> = emptyMap(), val hasFonts: Boolean = false) {
    companion object {
        val NONE: EmbeddedFiles = EmbeddedFiles()
    }
}
