package dittotrace.nets

/**
 * How equally long the nets of a class are to be. Those that are too short are measured against the longest. What is not asked for keeps
 * its limit, for when it is asked for again.
 */
data class EqualLengths(
    /** What all nets of the class may differ by. */
    val all: Limit = USUAL,
    /** What the two nets of a pair may differ by. */
    val inPairs: Limit = USUAL_IN_PAIRS,
    /** Whether delays are compared, and not lengths. */
    val isInTime: Boolean = false,
    /** Whether a net counts with the nets that it goes on in behind a part with two pins, such as a resistor. */
    val followsChains: Boolean = true,
) {
    /** A [length] in nanometres and a [delay] in attoseconds, of which one counts where it [isOn]. */
    data class Limit(val length: Int, val delay: Int, val isOn: Boolean = false)

    val isOn: Boolean get() = all.isOn || inPairs.isOn

    /** The limits that count, in nanometres or attoseconds; null where it is not asked for. */
    val within: Int? get() = amount(all)
    val withinPairs: Int? get() = amount(inPairs)

    private fun amount(limit: Limit): Int? = (if (isInTime) limit.delay else limit.length).takeIf { limit.isOn }

    companion object {
        private val USUAL = Limit(length = 500_000, delay = 3_000_000)
        private val USUAL_IN_PAIRS = Limit(length = 100_000, delay = 600_000)

        /** That of a class that asks for nothing. */
        val NONE: EqualLengths = EqualLengths()
    }
}
