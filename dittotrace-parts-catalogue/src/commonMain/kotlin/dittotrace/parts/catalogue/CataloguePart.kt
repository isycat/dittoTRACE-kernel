package dittotrace.parts.catalogue

import dittotrace.parts.AssemblyHouse

/** What one of a part costs where at least [from] of it are bought. */
data class PriceStep(val from: Int, val price: Double)

/** A part that a supplier sells. What the supplier does not say is empty or null. */
data class CataloguePart(
    /** The number by which the supplier knows the part. */
    val number: String,
    val maker: String = "",
    /** The number that the maker gives the part. */
    val makerNumber: String = "",
    val description: String = "",
    val category: String = "",
    /** What the part comes in, as `SOT-23`. */
    val case: String = "",
    val pins: Int? = null,
    val stock: Int? = null,
    /** In US dollars, the smallest amount first. */
    val prices: List<PriceStep> = emptyList(),
    val readiness: Readiness? = null,
    val dataSheet: String = "",
    /** How many are sold at least. */
    val leastOrder: Int = 1,
) {
    /** How ready an assembly house is to fit a part. */
    enum class Readiness {
        /** It is on the machines at all times. */
        BASIC,

        /** It has to be put on a machine first, for which the house may ask nothing. */
        PREFERRED,

        /** It has to be put on a machine first, for which the house asks a fee. */
        EXTENDED,
    }

    /** How many have to be bought to have [count]. */
    fun amountFor(count: Int): Int = if (count <= 0) 0 else maxOf(count, leastOrder)

    /** What it costs to have [count] of the part. Null where the supplier names no price. */
    fun costOf(count: Int): Double? {
        val amount = amountFor(count)
        val step = prices.lastOrNull { it.from <= amount } ?: prices.firstOrNull() ?: return null
        return amount * step.price
    }

    fun hasStockFor(count: Int): Boolean = stock == null || stock >= amountFor(count)

    /**
     * What to write into the fields of a symbol so that [house] fits this part. The number of the supplier counts only for a house that
     * has numbers of its own and this [isFromHouse], as another supplier may have the same number for something else.
     */
    fun fieldsFor(house: AssemblyHouse, isFromHouse: Boolean = house.numberPattern != null): Map<String, String> = buildMap {
        if (isFromHouse && house.numberPattern?.matches(number) == true) put(house.numberField, number)
        if (makerNumber.isNotEmpty()) put("MPN", makerNumber)
        if (maker.isNotEmpty()) put("Manufacturer", maker)
        if (dataSheet.isNotEmpty()) put("Datasheet", dataSheet)
    }
}
