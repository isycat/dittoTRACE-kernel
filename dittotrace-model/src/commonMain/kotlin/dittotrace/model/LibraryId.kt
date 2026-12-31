package dittotrace.model

/** The name of a symbol or footprint and of the library it is in. Files older than library tables leave [library] empty. */
data class LibraryId(val library: String, val name: String) : Comparable<LibraryId> {
    val isEmpty: Boolean get() = library.isEmpty() && name.isEmpty()

    /** Whether both parts are given. */
    val isComplete: Boolean get() = library.isNotEmpty() && name.isNotEmpty()

    /** Whether only the item is named, as older files do. */
    val isLegacy: Boolean get() = library.isEmpty() && name.isNotEmpty()

    override fun compareTo(other: LibraryId): Int = compareValuesBy(this, other, LibraryId::library, LibraryId::name)

    override fun toString(): String = if (library.isEmpty()) name else "$library:$name"

    companion object {
        val NONE: LibraryId = LibraryId("", "")

        /** Characters no item of a library may have in its name. */
        const val FORBIDDEN: String = "<>\"\\:\t\n\r"

        /** Characters the name of a library's file may not have on some system. */
        const val FORBIDDEN_IN_FILES: String = "$FORBIDDEN%$/?|*"

        /** Reads `library:name`, or a name alone; null where the name has a forbidden character. */
        fun parse(text: String): LibraryId? {
            val split = text.indexOf(':')
            val name = text.substring(split + 1)
            return if (firstForbidden(name) < 0) LibraryId(text.substring(0, maxOf(split, 0)), name) else null
        }

        /** As [parse], but with a name whose forbidden characters are repaired where there are some, so that nothing is unreadable. */
        fun parseRepaired(text: String): LibraryId = parse(text) ?: LibraryId("", repaired(text))

        /** Where the first character forbidden in an item's name is; -1 where there is none. */
        fun firstForbidden(name: String): Int = name.indexOfFirst { it in FORBIDDEN }

        /** [name] with `_` for each character its file could not have. */
        fun repaired(name: String): String = name.map { if (it in FORBIDDEN_IN_FILES) '_' else it }.joinToString("")
    }
}
