package dittotrace.board.checks

import dittotrace.maths.rounded
import dittotrace.syntax.formatPlaces

private const val NANOMETRES = 1e6
private const val PLACES = 4

/** Shorter lengths than this would show as 0. */
private const val LEAST_SHOWN = 50
private const val TEN = 10
private const val ALL_PLACES = 6
private const val MOST_PLACES = 10
private const val ATTOSECONDS = 1e6
private const val TIME_PLACES = 2

/** A length as messages give it. */
internal fun measure(length: Int): String = when {
    length <= 0 || length >= LEAST_SHOWN -> "${formatPlaces(length / NANOMETRES, PLACES)} mm"
    length < TEN -> "$length.000e-06 mm"
    else -> "${length / TEN}.${length % TEN}00e-05 mm"
}

/** A length, or a time in attoseconds, as messages give it. */
internal fun measure(amount: Double, isTime: Boolean): String = when {
    isTime -> "${formatPlaces(amount / ATTOSECONDS, TIME_PLACES)} ps"
    amount > 0 && amount < LEAST_SHOWN -> measure(amount.rounded())
    else -> "${formatPlaces(amount / NANOMETRES, PLACES)} mm"
}

/** A [limit] and an [actual] amount that breaks it, with as many places as it takes to tell them apart. */
internal fun measures(limit: Int, actual: Double, isTime: Boolean): Pair<String, String> {
    val short = measure(limit.toDouble(), isTime) to measure(actual, isTime)
    if (short.first != short.second) return short
    fun full(amount: Double) = "${formatPlaces(amount / NANOMETRES, MOST_PLACES).trimEnd('0').trimEnd('.')} ${if (isTime) "ps" else "mm"}"
    return full(limit.toDouble()) to full(actual)
}

private fun fullMeasure(length: Int): String {
    val text = formatPlaces(length / NANOMETRES, ALL_PLACES)
    return "${text.trimEnd('0').trimEnd('.')} mm"
}

/** A [limit] and an [actual] length that breaks it, with as many places as it takes to tell them apart. */
internal fun measures(limit: Int, actual: Int): Pair<String, String> {
    val short = measure(limit) to measure(actual)
    return if (short.first == short.second) fullMeasure(limit) to fullMeasure(actual) else short
}

/** [limit] and [actual] in degrees. */
internal fun angleMeasures(limit: Double, actual: Double): Pair<String, String> {
    val short = "${formatPlaces(limit, 1)}°" to "${formatPlaces(actual, 1)}°"
    if (short.first != short.second) return short
    fun full(degrees: Double) = "${formatPlaces(degrees, ALL_PLACES).trimEnd('0').trimEnd('.')}°"
    return full(limit) to full(actual)
}
