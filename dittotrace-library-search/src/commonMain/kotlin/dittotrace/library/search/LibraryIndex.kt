package dittotrace.library.search

import dittotrace.model.LibraryId
import dittotrace.model.compareNatural
import dittotrace.model.matchesWildcards

/** Something that was found, and how well it fits what was asked: the more, the better. */
data class LibraryFind(val entry: LibraryEntry, val score: Int)

/**
 * Searches the symbols, footprints and blocks of all libraries at once. All words that are asked for have to be somewhere in the name,
 * the keywords, the description or the fields of what is found, in any order. A word with `*` or `?` is a pattern for the name,
 * `pins:8` asks for a number of pins, and `lib:Device` for a library.
 */
class LibraryIndex(val entries: List<LibraryEntry>) {
    /** An entry with its texts as they are compared. */
    private class Card(val entry: LibraryEntry) {
        val name = entry.id.name.lowercase()
        val plainName = name.filter(Char::isLetterOrDigit)
        val library = entry.id.library.lowercase()
        val keywords = wordsOf(entry.keywords)
        val description = entry.description.lowercase()
        val fields = entry.fields.values.map { it.lowercase() }
    }

    private val cards = entries.map(::Card)
    val size: Int get() = cards.size

    /**
     * The best [most] entries of [kinds] for what is typed as [text], the best first. [favour] adds to the score, such as for what the
     * design uses already. Where nothing is typed all entries fit, so those with the most favour come first.
     */
    fun search(
        text: String,
        kinds: Set<LibraryEntry.Kind> = LibraryEntry.Kind.entries.toSet(),
        most: Int = Int.MAX_VALUE,
        favour: (LibraryEntry) -> Int = { 0 },
    ): List<LibraryFind> {
        val words = text.lowercase().split(' ', '\t', '\n').filter { it.isNotEmpty() }.map(::Word)
        val found = cards.asSequence().filter { it.entry.kind in kinds }.mapNotNull { card ->
            var score = 0
            for (word in words) score += word.scoreFor(card).also { if (it == 0) return@mapNotNull null }
            LibraryFind(card.entry, score + favour(card.entry))
        }
        return found.sortedWith(ORDER).take(most).toList()
    }

    /**
     * The footprints that suit [symbol], the best first: the one it comes with, then those its patterns ask for. With [hasSamePins] only those
     * with as many pads as it has pins, and where it has no patterns all of these.
     */
    fun footprintsFor(symbol: LibraryEntry, hasSamePins: Boolean = true): List<LibraryEntry> {
        val fitting = cards.map { it.entry }.filter { it.kind == LibraryEntry.Kind.FOOTPRINT && it.id != symbol.footprint }
            .filter { footprint -> symbol.filters.isEmpty() || symbol.filters.any { suits(it, footprint.id) } }
            .filter { !hasSamePins || it.pins == symbol.pins }
        val own = cards.find { it.entry.kind == LibraryEntry.Kind.FOOTPRINT && it.entry.id == symbol.footprint }?.entry
        return listOfNotNull(own) +
            if (symbol.filters.isEmpty() && !hasSamePins) emptyList() else fitting.sortedWith { a, b -> compareIds(a.id, b.id) }
    }

    private fun suits(pattern: String, id: LibraryId) = matchesWildcards(pattern, if (':' in pattern) "$id" else id.name, ignoreCase = true)

    /** A word that is asked for. */
    private class Word(text: String) {
        private val pins = text.removePrefix("pins:").takeIf { it != text }?.toIntOrNull()
        private val library = text.removePrefix("lib:").takeIf { it != text && it.isNotEmpty() }
        private val isPattern = '*' in text || '?' in text
        private val sought = text
        private val plain = text.filter(Char::isLetterOrDigit)

        /** How well the sought fits [card]; 0 where it does not. */
        fun scoreFor(card: Card): Int = when {
            pins != null -> if (card.entry.pins == pins) FIELD else 0
            library != null -> if (library in card.library) LIBRARY else 0
            isPattern -> if (matchesWildcards(sought, card.name)) PART_OF_NAME else 0
            else -> maxOf(scoreOfName(card), scoreOfRest(card))
        }

        private fun scoreOfName(card: Card): Int {
            val at = card.name.indexOf(sought)
            return when {
                card.name == sought -> WHOLE_NAME
                at == 0 -> START_OF_NAME
                at > 0 && !card.name[at - 1].isLetterOrDigit() -> WORD_OF_NAME
                at > 0 -> PART_OF_NAME
                plain.isEmpty() -> 0
                card.plainName.startsWith(plain) -> WORD_OF_NAME
                plain in card.plainName -> PART_OF_NAME
                else -> 0
            }
        }

        private fun scoreOfRest(card: Card): Int = when {
            sought in card.keywords -> KEYWORD
            card.keywords.any { it.startsWith(sought) } -> START_OF_KEYWORD
            card.fields.any { it.startsWith(sought) } -> FIELD
            card.library == sought -> LIBRARY
            card.description.hasWord(sought) -> WORD_OF_DESCRIPTION
            sought in card.description || sought in card.library || card.fields.any { sought in it } -> ANYWHERE
            else -> 0
        }

        private fun String.hasWord(word: String): Boolean {
            var at = indexOf(word)
            while (at >= 0) {
                val isWord = getOrNull(at - 1)?.isLetterOrDigit() != true && getOrNull(at + word.length)?.isLetterOrDigit() != true
                if (isWord) return true
                at = indexOf(word, at + 1)
            }
            return false
        }
    }

    private companion object {
        const val WHOLE_NAME = 100
        const val START_OF_NAME = 60
        const val WORD_OF_NAME = 45
        const val KEYWORD = 40
        const val PART_OF_NAME = 30
        const val START_OF_KEYWORD = 25
        const val FIELD = 20
        const val LIBRARY = 15
        const val WORD_OF_DESCRIPTION = 10
        const val ANYWHERE = 4

        /** The best first; of those as good as each other the one with the shorter name, which has less in it that was not asked for. */
        val ORDER: Comparator<LibraryFind> = compareByDescending<LibraryFind> { it.score }.thenBy { it.entry.id.name.length }
            .thenBy { it.entry.kind }.thenComparator { a, b -> compareIds(a.entry.id, b.entry.id) }

        fun wordsOf(text: String): Set<String> = text.lowercase().split(' ', ',', ';', '\t', '\n').filterTo(HashSet()) { it.isNotEmpty() }

        fun compareIds(a: LibraryId, b: LibraryId): Int =
            compareNatural(a.name, b.name).takeIf { it != 0 } ?: compareNatural(a.library, b.library)
    }
}
