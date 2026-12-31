package dittotrace.maths

/**
 * [a]·[b] + [c], rounded once. The parts are added up exactly, and the last bit of the smaller one is made odd where
 * it lost anything, so that the last sum cannot round the wrong way.
 */
fun fusedMultiplyAdd(a: Double, b: Double, c: Double): Double {
    val product = a * b
    val productRest = productRest(a, b, product)
    val low = productRest + c
    val lowRest = sumRest(productRest, c, low)
    val high = product + low
    val highRest = sumRest(product, low, high)
    val rest = highRest + lowRest
    val lost = sumRest(highRest, lowRest, rest)
    if (lost == 0.0 || rest.toRawBits() and 1L != 0L) return high + rest
    return high + Double.fromBits(rest.toRawBits() + if ((lost > 0) == (rest > 0)) 1 else -1)
}
