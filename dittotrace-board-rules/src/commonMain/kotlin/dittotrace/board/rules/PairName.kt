package dittotrace.board.rules

/**
 * What the name of one net of a pair says: the [base] both share, the name of the [partner], and whether this [isPositive].
 * The two differ in a `+` or `-`, or in a `P` or `N`, which only digits and `_` may follow.
 */
class PairName private constructor(val base: String, val partner: String, val isPositive: Boolean) {
    companion object {
        private val OPPOSITES = mapOf('+' to '-', '-' to '+', 'P' to 'N', 'N' to 'P')

        /** What [net] says, or null where it is not the name of one of a pair. */
        fun of(net: String): PairName? {
            val end = net.indexOfLast { it !in '0'..'9' && it != '_' }
            val sign = net.getOrNull(end) ?: return null
            val opposite = OPPOSITES[sign] ?: return null
            val base = net.substring(0, end)
            return PairName(base, base + opposite + net.substring(end + 1), sign == '+' || sign == 'P')
        }
    }
}
