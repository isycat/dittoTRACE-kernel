package dittotrace.board.rules

import dittotrace.board.view.PlacedItem
import dittotrace.model.valueNumber

/** A part of a condition that has a value for each question. */
internal fun interface Term {
    fun value(question: RuleQuestion): RuleValue
}

/** A part that does not depend on the question. */
internal class FixedTerm(val value: RuleValue) : Term {
    override fun value(question: RuleQuestion): RuleValue = value
}

/** Finds the item that a part of a condition is about. */
internal fun interface ItemTerm {
    fun item(question: RuleQuestion): PlacedItem?
}

/** When a rule holds: an expression in the language of KiCad's rules, ready to be asked. */
class RuleCondition private constructor(val text: String, private val term: Term?, private val lead: Term?, use: Use) {
    /** What a condition asks for, by which it can be told when to ask it again. */
    internal class Use {
        var pair = false
        var secondItem = false
        var places = false
        var moreThanNets = false
        val others = HashSet<OtherThings>()
    }

    /** Whether it can only be asked about two items. */
    val needsPair: Boolean = use.pair

    /** Whether it says something of the second item by itself, and not only of the two as a pair of nets. */
    val namesSecond: Boolean = use.secondItem

    /** Whether the answer depends on where items are. */
    val readsPlaces: Boolean = use.places

    /** Whether the answer is the same for all items of the same nets. */
    val readsOnlyNets: Boolean = !use.moreThanNets

    /** What the answer can depend on beside the items it is about. */
    internal val others: Set<OtherThings> = use.others

    /** Whether the condition holds, for the items in either order. */
    fun holds(question: RuleQuestion): Boolean = term == null || term.value(question).isTrue ||
        (question.b != null && term.value(question.swapped()).isTrue)

    /** Whether the condition holds for the items in their order. */
    internal fun holdsInOrder(question: RuleQuestion): Boolean = term == null || term.value(question).isTrue

    /** False where the condition holds for no pair in which the item of [question] comes first, whatever the other one is. */
    internal fun mayHoldFirst(question: RuleQuestion): Boolean = lead == null || lead.value(question).isTrue

    /** The value for the items in their order, for expressions that are no conditions. */
    internal fun value(question: RuleQuestion): RuleValue = term?.value(question) ?: RuleValue.YES

    /** A condition, or null with what is wrong with its text. What seems odd but has a meaning is in [doubts]. */
    class Parsed(val condition: RuleCondition?, val faults: List<RuleFault>, val doubts: List<RuleFault> = emptyList())

    companion object {
        fun parse(text: String): Parsed = parse(text, RuleUnits.NEEDED)

        internal fun parse(text: String, units: RuleUnits): Parsed {
            val tree = try {
                RuleSyntaxReader(text, units != RuleUnits.NONE).read()
            } catch (error: RuleSyntaxError) {
                return Parsed(null, listOf(error.fault))
            }
            val compiler = RuleCompiler(units)
            val term = tree?.let(compiler::compile)
            return Parsed(
                if (compiler.faults.isEmpty()) {
                    RuleCondition(
                        text,
                        term,
                        tree?.let {
                            RuleCompiler(units).lead(it)
                        },
                        compiler.use,
                    )
                } else {
                    null
                },
                compiler.faults,
                compiler.doubts,
            )
        }

        /** The value of [text], a calculation that asks about nothing, and the unit it is in. */
        internal fun calculate(text: String, units: RuleUnits): Calculated {
            val parsed = parse(text, units)
            val number = (parsed.condition?.term as? FixedTerm)?.value?.number
            return Calculated(number ?: 0.0, unitOf(text, units), parsed.faults + parsed.doubts)
        }

        private fun unitOf(text: String, units: RuleUnits): RuleUnit? = try {
            RuleSyntaxReader(text, units != RuleUnits.NONE).read()?.unit
        } catch (_: RuleSyntaxError) {
            null
        }
    }

    internal class Calculated(val value: Double, val unit: RuleUnit?, val faults: List<RuleFault>)
}

/** Whether numbers in an expression need a unit, may do without since they are degrees, or have none. */
internal enum class RuleUnits { NEEDED, DEGREES, NONE }

/** The unit of what a calculation comes to: that of the part which has one. */
private val Syntax.unit: RuleUnit? get() = when (this) {
    is Syntax.Measure -> unit
    is Syntax.Not -> of.unit
    is Syntax.Pair -> when (sign) {
        Syntax.Sign.PLUS, Syntax.Sign.MINUS, Syntax.Sign.TIMES, Syntax.Sign.OVER -> right.unit ?: left.unit
        else -> null
    }
    is Syntax.Quoted, is Syntax.Name, is Syntax.Call -> null
}

/** Makes terms of the tree of a condition, and takes down what is wrong with it. */
internal class RuleCompiler(private val units: RuleUnits) {
    val faults = ArrayList<RuleFault>()
    val doubts = ArrayList<RuleFault>()
    val use = RuleCondition.Use()
    private val numbers = ArrayList<Syntax.Measure>()

    fun compile(tree: Syntax): Term {
        val term = term(tree)
        val bare = numbers.singleOrNull()?.takeIf { it.unit == null }
        if (units == RuleUnits.NEEDED && bare != null) {
            doubts += RuleFault("Missing units for '${bare.text}' (must be mm, in, mil, deg, fs, or ps)", bare.at)
        }
        return term
    }

    /** What [tree] asks of the first item alone, all of which has to be so for the whole to hold; null where it asks nothing. */
    fun lead(tree: Syntax): Term? {
        if (tree !is Syntax.Pair || tree.sign != Syntax.Sign.AND) return if (tree.isAboutFirst) term(tree) else null
        val left = lead(tree.left) ?: return lead(tree.right)
        val right = lead(tree.right) ?: return left
        return Term { RuleValue.of(left.value(it).isTrue && right.value(it).isTrue) }
    }

    /** Whether it reads nothing but properties of the first item. */
    private val Syntax.isAboutFirst: Boolean get() = when (this) {
        is Syntax.Measure, is Syntax.Quoted -> true
        is Syntax.Name -> path.size > 1 && path[0].text == "A"
        is Syntax.Not -> of.isAboutFirst
        is Syntax.Pair -> left.isAboutFirst && right.isAboutFirst
        is Syntax.Call -> false
    }

    private fun term(tree: Syntax): Term = when (tree) {
        is Syntax.Measure -> {
            if (tree.text.isNotEmpty()) numbers += tree
            constant(RuleValue.Number(tree.value))
        }
        is Syntax.Quoted -> constant(RuleValue.Text(tree.text, isPattern = '*' in tree.text || '?' in tree.text))
        is Syntax.Name -> name(tree)
        is Syntax.Call -> call(tree)
        is Syntax.Not -> term(tree.of).let { part -> Term { RuleValue.of(!part.value(it).isTrue) } }
        is Syntax.Pair -> pair(tree)
    }

    private fun constant(value: RuleValue): Term = FixedTerm(value)

    private fun fault(at: Int, message: String): Term {
        faults += RuleFault(message, at)
        return constant(RuleValue.Missing)
    }

    /** What [name] stands for: a property of an item, a layer, or null. */
    private fun name(name: Syntax.Name): Term {
        val words = name.path.map { it.text }
        if (words.size == 1) return lone(name)
        val field = name.path.last()
        val isLayer = words[0] == "L" && words.size == 2 && field.text.equals("layer", ignoreCase = true)
        return if (isLayer) layer() else property(name.path.dropLast(1), field, name.at)
    }

    /** The property [field] of the item that [owner] names. */
    private fun property(owner: List<Syntax.Word>, field: Syntax.Word, at: Int): Term {
        val item = if (owner[0].text == "A" || owner[0].text == "B") item(owner) else null
        if (item == null) return fault(at, "Unrecognized item '${owner.joinToString(".") { it.text }}'")
        val property = RuleProperty.find(field.text) ?: return fault(field.at, "Unrecognized property '${field.text}'")
        val isOfNet = owner.size == 1 && NET_FIELDS.any { it.equals(field.text, ignoreCase = true) }
        if (!isOfNet) use.moreThanNets = true
        if (property.isPlace) use.places = true
        return Term { question -> item.item(question)?.let { property.read(it, question.facts) } ?: RuleValue.Missing }
    }

    private fun lone(name: Syntax.Name): Term {
        val word = name.path[0].text
        return when {
            word.equals("null", ignoreCase = true) -> constant(RuleValue.Unset)
            word == "L" -> layer()
            item(name.path) != null -> constant(RuleValue.Missing)
            else -> fault(name.at, "Unrecognized item '$word'")
        }
    }

    private fun layer(): Term {
        use.moreThanNets = true
        return Term { it.facts.layer(it.layer) }
    }

    /** The item that [path] names, such as `A` or `B.Parent`; null where it names none. */
    private fun item(path: List<Syntax.Word>): ItemTerm? {
        val steps = path.size - 1
        val isPath = path.drop(1).all { it.text.equals("parent", ignoreCase = true) }
        val base = path[0].text
        val isKnown = base == "A" || base == "B" || (steps == 0 && (base == "AB" || base == "L"))
        if (!isPath || !isKnown) return null
        if (base != "A" && base != "L") use.pair = true
        if (base == "B") use.secondItem = true
        if (steps > 0) use.moreThanNets = true
        return ItemTerm { question ->
            var item = when (base) {
                "A", "AB" -> question.a
                "B" -> question.b
                else -> null
            }
            repeat(steps) { item = item?.parent }
            item
        }
    }

    private fun call(call: Syntax.Call): Term {
        val item = item(call.of.path)
            ?: return fault(call.at, "Unrecognized item '${call.of.path.joinToString(".") { it.text }}'")
        val name = call.function.text
        val function = RuleFunction.find(name) ?: return fault(call.function.at, "Unrecognized function '$name'")
        val count = function.argumentCount
        if (call.arguments.size != count) {
            return fault(call.function.at, "Function '$name' takes $count ${if (count == 1) "argument" else "arguments"}")
        }
        if (!function.isAboutNets) {
            use.moreThanNets = true
            use.others += function.othersFor(call.arguments)
        }
        if (function.isAboutPlaces) use.places = true
        val arguments = call.arguments.map(::term)
        call.arguments.forEachIndexed { i, argument ->
            if (argument is Syntax.Quoted && argument.text.isEmpty()) function.missing(i)?.let { faults += RuleFault(it, argument.at) }
        }
        return Term { question ->
            val texts = arguments.map { it.value(question).asText() }
            val missing = texts.indexOfFirst { it.isEmpty() }.takeIf { it >= 0 }?.let(function::missing)
            if (missing != null) question.report(missing)
            val asked = item.item(question)
            if (missing != null || asked == null) function.nothing else function.answer(question, asked, texts)
        }
    }

    /** A class of parts can come from anywhere, and so can what an argument that is worked out names. */
    private fun RuleFunction.othersFor(arguments: List<Syntax>): OtherThings {
        val isPlain = arguments.all { it is Syntax.Quoted && !it.text.startsWith(CLASS_SELECTOR, ignoreCase = true) }
        return if (isPlain || others == OtherThings.NONE) others else OtherThings.ANYTHING
    }

    private fun RuleValue.asText(): String = if (this is RuleValue.Number) number.toString() else text

    private fun pair(tree: Syntax.Pair): Term {
        val left = term(tree.left)
        val right = term(tree.right)
        return when (tree.sign) {
            Syntax.Sign.AND -> Term { RuleValue.of(left.value(it).isTrue && right.value(it).isTrue) }
            Syntax.Sign.OR -> Term { RuleValue.of(left.value(it).isTrue || right.value(it).isTrue) }
            else -> {
                if (left is FixedTerm && right is FixedTerm) return constant(combine(tree.sign, left.value, right.value))
                val isLeftFixed = tree.left is Syntax.Quoted
                val isRightFixed = tree.right is Syntax.Quoted
                Term { question ->
                    val a = left.value(question)
                    val b = right.value(question)
                    combine(tree.sign, a.beside(b, isLeftFixed, question), b.beside(a, isRightFixed, question))
                }
            }
        }
    }

    /** This as a number where [other] is one and this reads like one. What is written in quotes [isFixed] and stays a text. */
    private fun RuleValue.beside(other: RuleValue, isFixed: Boolean, question: RuleQuestion): RuleValue {
        if (this !is RuleValue.Text || other !is RuleValue.Number) return this
        val number = if (isFixed) null else valueNumber(text)
        if (number == null) question.report("Type mismatch between '$text' and ${other.number}")
        return number?.let { RuleValue.Number(it) } ?: this
    }

    private fun combine(sign: Syntax.Sign, a: RuleValue, b: RuleValue): RuleValue = when (sign) {
        Syntax.Sign.EQUAL -> RuleValue.of(a.equalTo(b) == true)
        Syntax.Sign.NOT_EQUAL -> RuleValue.of(a.equalTo(b) == false)
        Syntax.Sign.AT_MOST -> RuleValue.of(a.number <= b.number)
        Syntax.Sign.AT_LEAST -> RuleValue.of(a.number >= b.number)
        Syntax.Sign.LESS -> RuleValue.of(a.number < b.number)
        Syntax.Sign.MORE -> RuleValue.of(a.number > b.number)
        Syntax.Sign.PLUS -> RuleValue.Number(a.number + b.number)
        Syntax.Sign.MINUS -> RuleValue.Number(a.number - b.number)
        Syntax.Sign.TIMES -> RuleValue.Number(a.number * b.number)
        else -> RuleValue.Number(a.number / b.number)
    }

    private companion object {
        val NET_FIELDS = listOf("NetClass", "NetName")
    }
}
