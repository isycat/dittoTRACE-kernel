package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.ChangesWhatWasTaken
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.NetItem
import dittotrace.board.editing.withoutAll

/**
 * A board under update with what a person has said to questions about it. What an answer does to a net is done to the [board] before it
 * is compared again, so that it does the same as if the person had done it by hand. [nets] says which net of the schematic one of the
 * board is, by handle, or that it is none, and [names] are all those that the schematic has.
 */
internal class AnsweredBoard private constructor(
    val board: Board,
    val answers: Map<QuestionId, Answer>,
    private val names: Set<String>,
    val nets: Map<Int, String?>,

    /** What was done for the answers, in words. */
    val texts: List<String>,
    private val used: Set<QuestionId>,
) {
    constructor(board: Board, answers: Map<QuestionId, Answer>, names: Set<String>) :
        this(board, answers, names, emptyMap(), emptyList(), emptySet())

    /** This with the answers to questions that are [open], or null where there is none that does anything more. */
    fun with(open: List<Question>): AnsweredBoard? {
        var result = this
        for (question in open) {
            val answer = answers[question.id]?.takeIf { question.id !in used } ?: continue
            result = result.with(question, answer) ?: continue
        }
        return result.takeIf { it !== this }
    }

    private fun with(question: Question, answer: Answer): AnsweredBoard? =
        if (question is Question.PartGone) ofPart(question, answer) else ofNet(question, answer)

    /** What becomes of a net that no longer is the one it was. */
    private fun ofNet(question: Question, answer: Answer): AnsweredBoard? {
        val name = when (question) {
            is Question.CopperLeft -> question.net
            is Question.Split -> question.net
            is Question.SameName -> question.net
            is Question.OwnName -> question.net
            else -> return null
        }
        val net = board.nets.find(name) ?: return null
        val id = question.id
        return when (question) {
            is Question.CopperLeft -> when (answer) {
                Answer.Remove -> withoutCopper(id, net)
                is Answer.Keep -> asOwn(id, net, answer.name)
                is Answer.IsNet -> isNet(id, net, answer.net)
                Answer.IsAnother -> if (question.isNameUsed) asAnother(id, net) else null
                else -> null
            }
            is Question.Split -> (answer as? Answer.IsNet)?.takeIf { it.net in question.successors }?.let { isNet(id, net, it.net) }
            is Question.SameName -> when {
                answer is Answer.IsNet && answer.net == name -> isNet(id, net, name)
                answer == Answer.IsAnother -> asAnother(id, net)
                else -> null
            }
            is Question.OwnName -> when {
                answer is Answer.IsNet && answer.net == name -> after(id, board.withOwn(net, false), nets + (net to name))
                answer is Answer.Keep && answer.name.isNotEmpty() -> asOwn(id, net, answer.name)
                else -> null
            }
        }
    }

    /** What becomes of a footprint whose part is gone. */
    private fun ofPart(question: Question.PartGone, answer: Answer): AnsweredBoard? {
        val handle = board.handles[question.footprint] ?: return null
        val footprint = board.items[handle] as Footprint
        return when (answer) {
            Answer.Remove -> after(question.id, board.withoutAll(setOf(handle)), text = "Removed footprint ${footprint.reference}.")
            is Answer.Keep -> {
                val own = footprint.copy(attributes = footprint.attributes + Footprint.Attribute.BOARD_ONLY)
                after(question.id, board.edited { set(handle, own) }, text = "Kept footprint ${footprint.reference} as the board's own.")
            }
            is Answer.IsPart -> {
                if (question.like.none { it.path == answer.path }) return null
                if (board.all<Footprint>().any { it.origin.path == answer.path }) return null
                val linked = footprint.copy(origin = footprint.origin.copy(path = answer.path))
                after(question.id, board.edited { set(handle, linked) }, text = "Linked footprint ${footprint.reference} to its new part.")
            }
            else -> null
        }
    }

    private fun after(id: QuestionId, board: Board = this.board, nets: Map<Int, String?> = this.nets, text: String? = null) =
        AnsweredBoard(board, answers, names, nets, texts + listOfNotNull(text), used + id)

    private fun isNet(id: QuestionId, net: Int, name: String): AnsweredBoard? =
        if (name in names) after(id, nets = nets + (net to name)) else null

    private fun asOwn(id: QuestionId, net: Int, name: String): AnsweredBoard? {
        val old = board.nets.name(net)
        if (name.isEmpty() || name == old) return after(id, board.withOwn(net, true), nets - net, "Kept net $old as the board's own.")
        if (!isFree(name)) return null
        return after(id, called(net, name).withOwn(net, true), nets - net, "Kept net $old as the board's own, called $name.")
    }

    /** The net is none of the schematic, which calls another so. */
    private fun asAnother(id: QuestionId, net: Int): AnsweredBoard {
        val old = board.nets.name(net)
        val name = generateSequence(1) { it + 1 }.map { "${old}_$it" }.first(::isFree)
        return after(id, called(net, name), nets + (net to null), "Renamed net $old to $name.")
    }

    private fun isFree(name: String) = board.nets.find(name) == null && name !in names

    private fun called(net: Int, name: String): Board {
        val renamed = board.copy(nets = board.nets.edited { rename(mapOf(net to name)) })

        @OptIn(ChangesWhatWasTaken::class)
        return renamed.withTaken(renamed.taken.withNetsRenamed(mapOf(board.nets.name(net) to name)))
    }

    private fun Board.withOwn(net: Int, isOwn: Boolean) = copy(nets = nets.edited { this[net] = this[net].copy(isOwn = isOwn) })

    private fun withoutCopper(id: QuestionId, net: Int): AnsweredBoard {
        val copper = board.copperOn(net)
        val gone = HashSet<Int>()
        board.items.forEach { handle, item -> if (isCopperOfNet(item) && (item as NetItem).net == net) gone += handle }
        // What is made from values goes with the last that was made.
        val ids = gone.mapTo(HashSet()) { board.items[it].id }
        board.items.forEach { handle, item ->
            if (item is Generator && item.members.isNotEmpty() && ids.containsAll(item.members)) gone += handle
        }
        val text = "Removed what was on net ${board.nets.name(net)}: ${copper.tracks} tracks, ${copper.vias} vias, ${copper.areas} areas."
        return after(id, board.withoutAll(gone), nets, text)
    }
}
