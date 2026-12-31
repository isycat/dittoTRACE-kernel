package dittotrace.model

/**
 * Something worked out from a design, kept until what it reads changes. [reads] names the parts of a design it reads;
 * while each of them is the same object the last result stands. [compute] is given the last result and the design it
 * came from, so that it can bring the one up to date with the other.
 */
class Derived<S : Any, R : Any>(private val reads: (S) -> List<Any?>, private val compute: (design: S, last: Last<S, R>?) -> R) {
    class Last<S, R>(val design: S, val result: R)

    private var inputs = emptyList<Any?>()
    private var last: Last<S, R>? = null

    /** How often [compute] ran. */
    var runs: Int = 0
        private set

    operator fun get(design: S): R {
        val now = reads(design)
        val kept = last
        if (kept != null && now.size == inputs.size && now.indices.all { now[it] === inputs[it] }) return kept.result
        val result = compute(design, kept)
        runs++
        inputs = now
        last = Last(design, result)
        return result
    }
}
