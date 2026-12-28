package dittotrace.easyeda

import dittotrace.parts.catalogue.SupplierCall

/** What EasyEDA answered at the time [seconds], as the host keeps it on the computer it runs on. */
data class KeptAnswer(val text: String, val seconds: Long)

/**
 * Says when to ask EasyEDA, so that it gets as few calls as can be: only for a part that somebody has picked, one at a time, and not
 * again for one whose answer is still at hand. There is one of these for the whole program. Times are in seconds.
 */
class EasyEdaAsker(private val library: String = "EasyEDA") {
    sealed interface Step {
        /** No call is needed. An answer that [isOld] is one that EasyEDA cannot be asked again for at the moment. */
        data class Use(val answer: EasyEdaAnswer, val isOld: Boolean = false) : Step

        /** The host makes this [call] and hands the answer to [take], or to [answered] where it is a file. */
        data class Ask(val call: SupplierCall) : Step

        /** Nothing may be asked for so many [seconds]. */
        data class Wait(val seconds: Long) : Step
    }

    private var freeAt = Long.MIN_VALUE
    private var refusals = 0

    /** What to do for the part [number] at the time [now]. [kept] is what the host has for it. Set [isAnew] where somebody wants it renewed. */
    fun next(number: String, kept: KeptAnswer?, now: Long, isAnew: Boolean = false): Step {
        val call = EasyEda.part(number)
        val known = kept?.let { EasyEda.read(it.text, library) }?.takeIf { it.isKept } ?: return ask(call, now)
        val limit = if (isAnew) {
            LEAST_AGE
        } else if (known is EasyEdaAnswer.Found) {
            FOUND_FOR
        } else {
            NOT_FOUND_FOR
        }
        if (now - kept.seconds in 0 until limit) return Step.Use(known)
        return ask(call, now).takeIf { it is Step.Ask } ?: Step.Use(known, isOld = true)
    }

    /** What to do for a file that the host does not have yet, as that of a 3D model. */
    fun ask(call: SupplierCall, now: Long): Step {
        if (now < freeAt) return Step.Wait(freeAt - now)
        // Until there is an answer nothing else is asked, unless none comes.
        freeAt = now + LONGEST_CALL
        return Step.Ask(call)
    }

    /** Reads what a call for a part gave. The host keeps [text] where the answer [is to be kept][EasyEdaAnswer.isKept]. */
    fun take(status: Int?, text: String, now: Long, retryAfter: Long? = null): EasyEdaAnswer {
        val answer = when (status) {
            in FINE -> EasyEda.read(text, library)
            NOT_FOUND -> EasyEdaAnswer.NotFound
            else -> EasyEdaAnswer.Refused(status?.toString().orEmpty())
        }
        note(answer is EasyEdaAnswer.Refused, now, retryAfter)
        return answer
    }

    /** Takes note of the [status] that a call for a file gave, null where there was no connection, and says whether it brought the file. */
    fun answered(status: Int?, now: Long, retryAfter: Long? = null): Boolean {
        note(status !in FINE && status != NOT_FOUND, now, retryAfter)
        return status in FINE
    }

    /** After a refusal the wait is twice as long each time, and never shorter than EasyEDA says. */
    private fun note(isRefusal: Boolean, now: Long, retryAfter: Long?) {
        refusals = if (isRefusal) refusals + 1 else 0
        val pause = if (isRefusal) (FIRST_WAIT shl minOf(refusals - 1, MOST_DOUBLED)).coerceAtMost(LONGEST_WAIT) else PAUSE
        freeAt = now + maxOf(pause, retryAfter ?: 0)
    }

    companion object {
        private const val HOUR = 3600L
        private const val DAY = 24 * HOUR

        /** How long an answer is good. */
        const val FOUND_FOR: Long = 30 * DAY
        const val NOT_FOUND_FOR: Long = DAY

        /** Whoever asks for an answer to be renewed gets the one there is where it is not even this old. */
        const val LEAST_AGE: Long = 60
        private const val PAUSE = 1L
        private const val LONGEST_CALL = 60L
        private const val FIRST_WAIT = 60L
        private const val LONGEST_WAIT = HOUR
        private const val MOST_DOUBLED = 10
        private const val NOT_FOUND = 404
        private val FINE = 200..299
    }
}
