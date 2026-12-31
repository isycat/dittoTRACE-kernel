package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.ChangesWhatWasTaken
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.Taken
import dittotrace.board.TakenPart
import dittotrace.board.sync.ChangeId.Kind
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.UuidPath

/** Something that a footprint and its schematic both say of a part. It is the change of [kind] that has it otherwise. */
internal class Fact<T>(val kind: Kind, val detail: String, val of: (TakenPart) -> T, val with: TakenPart.(T) -> TakenPart) {
    val key: Pair<Kind, String> get() = kind to detail

    companion object {
        val REFERENCE = Fact(Kind.REFERENCE, "", TakenPart::reference) { copy(reference = it) }
        val FOOTPRINT = Fact(Kind.FOOTPRINT, "", TakenPart::source) { copy(source = it) }

        /** The value where [name] says so, and else the field of that name. "" is none. */
        fun field(name: String): Fact<String> = Fact(
            if (name == FootprintField.VALUE) Kind.VALUE else Kind.FIELD,
            if (name == FootprintField.VALUE) "" else name,
            { it.fields[name].orEmpty() },
        ) { copy(fields = if (it.isEmpty()) fields - name else fields + (name to it)) }

        fun attribute(attribute: Footprint.Attribute, name: String): Fact<Boolean> =
            Fact(Kind.ATTRIBUTE, name, { attribute in it.attributes }) {
                copy(attributes = if (it) attributes + attribute else attributes - attribute)
            }

        fun pads(number: String): Fact<List<String>> =
            Fact(Kind.NET, number, { it.pads[number].orEmpty() }) { copy(pads = pads + (number to it)) }
    }
}

/**
 * Tells who changed what: the schematic, or the [board] since the two last matched. What was changed on the board only is not taken back,
 * and of what both have changed a person says which it is to be, in [answers].
 */
internal class Authors(private val board: Board, private val answers: Map<QuestionId, Answer>, private val overridesBoard: Boolean) {
    /** A footprint that was changed on the board: what it says [now], and what its schematic said. */
    private class Hand(val now: TakenPart, var then: TakenPart) {
        /** What is one with the schematic again. */
        val settled = HashSet<Pair<Kind, String>>()

        /** What [then] has as the schematic says it now, by the names that nets have now. */
        val current = HashSet<Pair<Kind, String>>()
    }

    private val hands = HashMap<Uuid, Hand>().also { map ->
        board.items.forEach { _, item ->
            if (item is Footprint) board.taken.of(item, board)?.let { map[item.id] = Hand(TakenPart.of(item, board.nets), it) }
        }
    }

    /** What was changed on the board alone, and is a matter for the schematic. */
    val ofBoard = LinkedHashMap<ChangeId, SingleChange>()
    val questions = LinkedHashMap<QuestionId, Question>()

    /** Whether anything of [footprint] was changed on the board. */
    fun hasChanged(footprint: Footprint): Boolean = footprint.id in hands

    /** Whether [fact] of [footprint] was changed on the board. */
    fun <T> isOfBoard(footprint: Footprint, fact: Fact<T>): Boolean =
        hands[footprint.id]?.let { fact.of(it.now) != fact.of(it.then) } == true

    /** Whether [fact] of [footprint] is as the board has it, and not as its schematic had it or a person wants it from there. */
    private fun <T> isLeft(footprint: Footprint, fact: Fact<T>): Boolean =
        !overridesBoard && isOfBoard(footprint, fact) && answers[questionOf(footprint, fact)] != Answer.Schematic

    /** What the pads called [number] were on when the schematic last had a say, or null where that is what they are on. */
    fun netsThen(footprint: Footprint, number: String): List<String>? {
        val fact = Fact.pads(number)
        return if (isLeft(footprint, fact)) hands.getValue(footprint.id).then.pads[number].orEmpty() else null
    }

    /** The nets that pads were put on by hand, and which their schematic has elsewhere. */
    val byHand = HashSet<Int>()

    /**
     * Whether [pad] of [footprint] says nothing of which net its own is, as it was put there on the board. It does where one of the
     * [wanted] nets of its pin is called the same.
     */
    fun isByHand(footprint: Footprint, pad: Pad, wanted: Set<String?>?): Boolean {
        val then = netsThen(footprint, pad.number) ?: return false
        val name = board.nets.name(pad.net)
        return (name !in then && wanted?.contains(name) != true).also { if (it) byHand += pad.net }
    }

    /** The net that the schematic had [pad] on, by which that is still known, or none where the board no longer has it. */
    fun netThen(footprint: Footprint, pad: Pad): Int = netsThen(footprint, pad.number)?.singleOrNull()?.let(board.nets::find) ?: Nets.NONE

    private fun questionOf(footprint: Footprint, fact: Fact<*>) =
        QuestionId(QuestionId.Kind.BOTH, "${footprint.id} ${fact.kind} ${fact.detail}")

    /**
     * Whether the schematic may have [fact] of [footprint] its way, which is [wanted] and not as the board has it. [isUnchanged] says
     * whether the schematic has it as before, and [inWords] how each of the values reads.
     */
    fun <T> isForSchematic(
        footprint: Footprint,
        fact: Fact<T>,
        wanted: T,
        isUnchanged: (T) -> Boolean = { it == wanted },
        inWords: (T) -> String = { "$it" },
    ): Boolean {
        if (!isLeft(footprint, fact)) return true
        val hand = hands.getValue(footprint.id)
        val (then, now) = fact.of(hand.then) to fact.of(hand.now)
        val id = questionOf(footprint, fact)
        if (isUnchanged(then) || answers[id] == Answer.Board) {
            hand.then = fact.with(hand.then, wanted)
            hand.current += fact.key
            val change = footprint.change(fact.kind, fact.detail)
            val what = listOf(footprint.reference, fact.kind.name.lowercase(), fact.detail).filter { it.isNotEmpty() }.joinToString(" ")
            ofBoard[change] = SingleChange(change, listOf("Changed $what on the board from '${inWords(wanted)}' to '${inWords(now)}'."))
        } else {
            questions[id] = Question.BothChanged(
                id,
                footprint.change(fact.kind, fact.detail),
                footprint.reference,
                inWords(then),
                inWords(wanted),
                inWords(now),
            )
        }
        return false
    }

    /** Notes that [fact] of [footprint] is as the schematic has it now. */
    fun settle(footprint: Footprint, fact: Fact<*>) {
        hands[footprint.id]?.settled?.add(fact.key)
    }

    /**
     * How [updated] matches its schematic: as it is, but for what was changed on the board and still is. What [nets] were called is what
     * [nameNow] makes of it now.
     */
    @OptIn(ChangesWhatWasTaken::class)
    fun takenOf(updated: Board, removed: Map<UuidPath, String>, isKnown: Boolean, nameNow: (String) -> String): Taken {
        val footprints = HashMap<Uuid, Footprint>()
        val changed = HashMap<Uuid, TakenPart>()
        updated.items.forEach { _, item ->
            if (item !is Footprint) return@forEach
            footprints[item.id] = item
            val hand = hands[item.id] ?: return@forEach
            var then = TakenPart.of(item, updated.nets)
            for (fact in factsOf(hand)) then = then.kept(fact, hand, nameNow)
            if (then != TakenPart.of(item, updated.nets)) changed[item.id] = then
        }
        return Taken(footprints, updated.nets, changed, removed, isKnown)
    }

    private fun <T> TakenPart.kept(fact: Fact<T>, hand: Hand, nameNow: (String) -> String): TakenPart {
        val then = fact.of(hand.then)
        // Names of before the update say nothing beside those of now.
        if (fact.key in hand.settled || (fact.key !in hand.current && then == fact.of(hand.now))) return this
        val nets = hand.then.pads[fact.detail].orEmpty()
        return when {
            fact.kind != Kind.NET -> fact.with(this, then)
            // The pads of another footprint can have other numbers.
            fact.detail !in pads -> this
            else -> copy(pads = pads + (fact.detail to if (fact.key in hand.current) nets else nets.map(nameNow)))
        }
    }

    private fun factsOf(hand: Hand): List<Fact<*>> = buildList {
        add(Fact.REFERENCE)
        add(Fact.FOOTPRINT)
        for (name in hand.now.fields.keys + hand.then.fields.keys) add(Fact.field(name))
        for ((attribute, name) in LINKED_NAMES) add(Fact.attribute(attribute, name))
        for (number in hand.now.pads.keys) add(Fact.pads(number))
    }
}

/** What changes call the flags of a part that its symbol has too. */
internal val LINKED_NAMES: Map<Footprint.Attribute, String> = mapOf(
    Footprint.Attribute.NOT_IN_BOM to "exclude from BOM",
    Footprint.Attribute.NOT_IN_SIMULATION to "exclude from simulation",
    Footprint.Attribute.NOT_FITTED to "Do not place",
    Footprint.Attribute.NOT_IN_POSITION_FILES to "exclude from position files",
)

/** Whether [board] is the footprint that [wanted] asks for, as the name that a fact has. */
internal fun sameName(board: LibraryId, wanted: LibraryId): LibraryId = if (isSameFootprint(board, wanted)) board else wanted
