package dittotrace.testkit

import kotlin.math.abs
import kotlin.test.fail

/** Fails where [actual] is more than [percent] of either number away from [expected]. */
fun assertClose(expected: Double, actual: Double, percent: Double) {
    val difference = abs(expected - actual)
    val isClose = difference <= abs(expected) * percent / PERCENT && difference <= abs(actual) * percent / PERCENT
    if (!isClose) fail("expected $expected to within $percent%, but got $actual")
}

private const val PERCENT = 100.0
