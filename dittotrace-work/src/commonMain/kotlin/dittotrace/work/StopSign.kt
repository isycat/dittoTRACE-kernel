package dittotrace.work

/** Tells long work whether it is still wanted. Several threads ask it at once. */
fun interface StopSign {
    fun isUp(): Boolean

    /** Ends the work with [Stopped] when the sign is up. */
    fun check() {
        if (isUp()) throw Stopped()
    }

    companion object {
        val NEVER = StopSign { false }
    }
}

/** Ends work that is no longer wanted. */
class Stopped : RuntimeException("The work was stopped")
