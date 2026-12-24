package dittotrace.model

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
