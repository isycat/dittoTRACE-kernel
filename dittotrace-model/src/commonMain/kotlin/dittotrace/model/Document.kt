package dittotrace.model

/** What became of a command: the design after it, or why it was refused and the handles of the items in the way. */
sealed interface Outcome<out S> {
    data class Done<S>(val design: S) : Outcome<S>

    data class Refused(val reason: String, val items: List<Int> = emptyList()) : Outcome<Nothing>
}

/** One change of a design. It is plain data, so it can be sent to where the document is kept. */
interface Command<S> {
    /** What an undo list shows. */
    val name: String

    fun applyTo(design: S): Outcome<S>
}

/** [commands] one after the other as one step, which is refused where one of them is. */
data class CommandSeries<S>(override val name: String, val commands: List<Command<S>>) : Command<S> {
    override fun applyTo(design: S): Outcome<S> = commands.fold<Command<S>, Outcome<S>>(Outcome.Done(design)) { so, command ->
        if (so is Outcome.Done) command.applyTo(so.design) else so
    }
}

/** A step a document took from one state of its design to another. What differs is found by comparing the two. */
class Change<S>(val before: S, val after: S, val command: String, val kind: Kind) {
    enum class Kind { DONE, UNDONE, REDONE }
}

/**
 * An open design: its present state, the states an undo goes back to, and those who are told of each change. States
 * are immutable, so work on any of them goes on while the design is edited.
 */
class Document<S : Any>(initial: S, private val undoLimit: Int = DEFAULT_UNDO_LIMIT) {
    private class Step<S>(val name: String, val state: S)

    var current: S = initial
        private set

    private val undone = ArrayDeque<Step<S>>()
    private val done = ArrayDeque<Step<S>>()
    private val listeners = mutableListOf<(Change<S>) -> Unit>()

    /** The names of the commands that can be undone and redone, the next one first. */
    val undoable: List<String> get() = done.asReversed().map { it.name }
    val redoable: List<String> get() = undone.asReversed().map { it.name }

    /** Applies [command]. One that changes nothing leaves nothing to undo. */
    fun run(command: Command<S>): Outcome<S> = command.applyTo(current).also { if (it is Outcome.Done) take(command.name, it.design) }

    /**
     * Applies [command] in place of the last one, as a drag does with each move of the pointer: both start from the same
     * state and one undo takes back either.
     */
    fun amend(command: Command<S>): Outcome<S> {
        val last = done.lastOrNull() ?: return run(command)
        val outcome = command.applyTo(last.state)
        if (outcome is Outcome.Done) {
            done.removeLast()
            done.addLast(Step(command.name, last.state))
            undone.clear()
            move(outcome.design, command.name, Change.Kind.DONE)
        }
        return outcome
    }

    private fun take(name: String, design: S) {
        if (design === current) return
        done.addLast(Step(name, current))
        if (done.size > undoLimit) done.removeFirst()
        undone.clear()
        move(design, name, Change.Kind.DONE)
    }

    /** Goes back one command; false where there is none to undo. */
    fun undo(): Boolean = step(done, undone, Change.Kind.UNDONE)

    fun redo(): Boolean = step(undone, done, Change.Kind.REDONE)

    private fun step(from: ArrayDeque<Step<S>>, to: ArrayDeque<Step<S>>, kind: Change.Kind): Boolean {
        val step = from.removeLastOrNull() ?: return false
        to.addLast(Step(step.name, current))
        move(step.state, step.name, kind)
        return true
    }

    private fun move(state: S, command: String, kind: Change.Kind) {
        val change = Change(current, state, command, kind)
        current = state
        listeners.toList().forEach { it(change) }
    }

    /** Calls [listener] after every change until the function this gives is called. */
    fun listen(listener: (Change<S>) -> Unit): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }

    private companion object {
        const val DEFAULT_UNDO_LIMIT = 1000
    }
}
