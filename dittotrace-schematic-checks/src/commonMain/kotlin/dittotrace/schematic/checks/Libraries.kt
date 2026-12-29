package dittotrace.schematic.checks

import dittotrace.model.LibraryId
import dittotrace.model.Lookup
import dittotrace.schematic.LibrarySymbol

/** What the program around the kernel knows that a schematic is checked against. */
interface Libraries {
    /** Whether a library that isn't here is a fault of what is from it, or else nothing is said about that. */
    val isWhole: Boolean get() = true

    /** A symbol with what it takes over from its parent. */
    fun symbol(id: LibraryId): Lookup<LibrarySymbol>

    /** The numbers of the pads of a footprint. */
    fun footprint(id: LibraryId): Lookup<Set<String>>

    /** What a variable of the program's surroundings stands for, such as a folder of libraries. */
    fun variable(name: String): String? = null
}
