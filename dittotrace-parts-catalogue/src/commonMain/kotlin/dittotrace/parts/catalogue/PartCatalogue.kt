package dittotrace.parts.catalogue

import dittotrace.model.compareNatural

/** What is wanted of the parts that are looked for. */
data class PartWish(
    /** How many are needed. Parts of which fewer are in stock come last. */
    val count: Int = 1,
    /** Whether only those are wanted that are in stock in that number. */
    val onlyInStock: Boolean = false,
    /** Which are wanted by how ready the house is to fit them. */
    val readiness: Set<CataloguePart.Readiness> = CataloguePart.Readiness.entries.toSet(),
    /** What the part has to come in, by the name of a case or of a footprint. */
    val case: String = "",
)

/** A part that was found. [isInStock] is about as many as were asked for. */
data class PartFind(val part: CataloguePart, val isInStock: Boolean, val cost: Double?)

/**
 * Parts of one supplier as they were at one time. The host gets them, from a file or from the supplier with a key of the user, and says
 * who they are from: what is shown of them has to name [supplier], and [asOf] when stock and prices were true.
 */
class PartCatalogue(val supplier: String, val asOf: String, val parts: List<CataloguePart>) {
    private class Card(val part: CataloguePart) {
        val numbers = listOf(part.number, part.makerNumber).map { it.lowercase() }
        val words = PartWord.all(part.description) + PartWord.all(part.case)
        val texts = listOf(part.description, part.category, part.maker, part.case).map { it.lowercase() }
    }

    private val cards by lazy(LazyThreadSafetyMode.PUBLICATION) { parts.map(::Card) }
    private val byNumber = parts.associateBy { it.number.uppercase() }
    private val byMakerNumber = parts.filter { it.makerNumber.isNotEmpty() }.groupBy { it.makerNumber.uppercase() }

    /** The part with this [number], which the supplier or, where only one part has it, its maker gave it. */
    fun find(number: String): CataloguePart? = number.trim().uppercase().let { byNumber[it] ?: byMakerNumber[it]?.singleOrNull() }

    /**
     * The best [most] parts for what is typed as [text]. All words have to fit, values by what they mean: `4k7 0603 1%`. Numbers that are
     * typed whole come first, then parts that are in stock, then those that are the least trouble to fit, then the cheapest.
     */
    fun search(text: String, wish: PartWish = PartWish(), most: Int = Int.MAX_VALUE): List<PartFind> {
        val words = text.split(' ', '\t', '\n').map(::PartWord).filter { it.text.isNotEmpty() }
        return cards.asSequence().filter { it.part.suits(wish) }.mapNotNull { card ->
            var score = 0
            for (word in words) score += score(word, card).also { if (it == 0) return@mapNotNull null }
            val part = card.part
            // Of the words only that a number was typed counts for the order: whatever else fits, fits.
            score / NUMBER to PartFind(part, part.hasStockFor(wish.count), part.costOf(wish.count))
        }.sortedWith(ORDER).take(most).map { it.second }.toList()
    }

    private fun CataloguePart.suits(wish: PartWish): Boolean = (!wish.onlyInStock || hasStockFor(wish.count)) &&
        (readiness == null || readiness in wish.readiness) &&
        (wish.case.isEmpty() || PartCase.compare(wish.case, case) == PartCase.Likeness.SAME)

    private fun score(word: PartWord, card: Card): Int = when {
        word.text in card.numbers -> NUMBER
        card.words.any { it.text == word.text || it.isSameValueAs(word) } -> FITS
        // A value that is not there is not to be found in the middle of another, as 10k in 110k.
        word.value != null && card.numbers.none { it.startsWith(word.text) } -> 0
        card.numbers.any { word.text in it } || card.texts.any { word.text in it } -> FITS
        else -> 0
    }

    private companion object {
        const val FITS = 1
        const val NUMBER = 1000

        val ORDER: Comparator<Pair<Int, PartFind>> = compareByDescending<Pair<Int, PartFind>> { it.first }
            .thenByDescending { it.second.isInStock }
            .thenBy { it.second.part.readiness ?: CataloguePart.Readiness.EXTENDED }
            .thenBy { it.second.cost ?: Double.MAX_VALUE }
            .thenComparator { a, b -> compareNatural(a.second.part.number, b.second.part.number) }
    }
}
