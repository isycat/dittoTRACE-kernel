package dittotrace.schematic.checks

import dittotrace.model.LibraryId
import dittotrace.schematic.LibrarySymbol

/** What came of looking for something in a library. */
sealed interface Lookup<out T> {
    data class Found<T>(val item: T) : Lookup<T>

    /** The library is there, but not the item. */
    data object NoItem : Lookup<Nothing>

    /** No library has the name. */
    data object NoLibrary : Lookup<Nothing>

    /** The library is turned off. */
    data object Disabled : Lookup<Nothing>

    /** There is nothing to read at [address], where the library is said to be. */
    data class Unreadable(val address: String) : Lookup<Nothing>
}

/** What the program around the kernel knows that a schematic is checked against. */
interface Libraries {
    /** A symbol with what it takes over from its parent. */
    fun symbol(id: LibraryId): Lookup<LibrarySymbol>

    /** The numbers of the pads of a footprint. */
    fun footprint(id: LibraryId): Lookup<Set<String>>

    /** What a variable of the program's surroundings stands for, such as a folder of libraries. */
    fun variable(name: String): String? = null
}
