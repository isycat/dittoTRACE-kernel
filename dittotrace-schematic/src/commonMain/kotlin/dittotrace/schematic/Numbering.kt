package dittotrace.schematic

/** How symbols get their numbers. */
data class Numbering(
    val order: Order = Order.BY_X,
    val start: Start = Start.AFTER_FIRST,

    /** The number before the lowest that is given, where sheets do not say so. */
    val first: Int = 0,

    /** Whether a number whose symbol is gone can be given again. */
    val reuses: Boolean = true,

    /** The references that symbols have or had. */
    val used: UsedReferences = UsedReferences.NONE,
) {
    /** Which symbols of a sheet are numbered first: those to the left, or those at the top. */
    enum class Order { BY_X, BY_Y }

    /** Where the numbers of a sheet start: with all others after [first], or at its page times [step]. */
    enum class Start(val step: Int) { AFTER_FIRST(0), SHEET_X_100(step = 100), SHEET_X_1000(step = 1000) }
}
