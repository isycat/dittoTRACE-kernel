package dittotrace.board.rules

import dittotrace.model.LayerSet
import dittotrace.nets.EqualLengths
import dittotrace.nets.NetClass
import dittotrace.nets.NetClassFinder
import dittotrace.nets.NetClasses
import dittotrace.syntax.formatNumber

/**
 * Says in rule files of KiCad which net classes ask for equal lengths, and finds that in such files. [nets] are the names of those on the
 * board. KiCad knows no such setting of a class, but rules for its nets.
 */
class EqualLengthRules(private val classes: NetClasses, nets: Collection<String>) {
    private val sums = NetClassFinder(classes).let { finder -> nets.map { finder[it].classes }.distinct() }

    /** The names of classes that nets go by which have the one called [name] too. */
    private fun before(name: String): List<String> = sums.filter { sum -> sum.any { it.name == name } }.map { it.first().name }
        .filter { it != name }.distinct().sorted()

    private fun conditionOf(name: String): String = (listOf(call(name)) + before(name).map { "!${call(it)}" }).joinToString(" && ")

    /** The rules for the [group], each as it stands in a file. */
    private fun rulesFor(group: NetClass): List<String> {
        val equal = group.equalLengths
        val condition = "(condition \"${conditionOf(group.name)}\")"
        fun rule(what: String, most: Int, option: String, more: String = ""): String {
            val limit = if (equal.isInTime) "${formatNumber(most / PICOSECOND)}ps" else "${formatNumber(most / MILLIMETRE)}mm"
            val name = "${group.name}, $what".replace('"', '\'').replace('\\', '/')
            return "(rule \"$name\"\n\t$condition\n\t(constraint skew (max $limit)$option)$more)"
        }
        // Of two rules about skew KiCad only goes by the last, unless the other one asks for something else too.
        val asksMore = if (equal.within == null) "" else "\n\t(constraint length (min 0mm))"
        return listOfNotNull(
            equal.withinPairs?.let { rule("equal lengths inside a pair", it, " (within_diff_pairs)", asksMore) },
            equal.within?.let { rule("equal lengths", it, "") },
        )
    }

    private val all: List<String> get() =
        classes.classes.values.filter { it.equalLengths.isOn }.sortedBy { it.name }.flatMap(::rulesFor)

    /** The rule file [text] with rules for equal lengths, before all others as these are to win. Null where there is nothing to say. */
    fun addedTo(text: String?): String? {
        val own = all.joinToString("\n\n").ifEmpty { return text }
        val version = text?.let { RuleBlocks(it).read().firstOrNull { block -> block.head == "version" } }
        val head = if (text == null || version == null) "(version 1)" else text.substring(0, version.end)
        val rest = text?.substring(version?.end ?: 0).orEmpty().trim('\n', '\r')
        return "$head\n\n$own\n" + if (rest.isBlank()) "" else "\n$rest\n"
    }

    /** What a file says: the [classes] with what its rules ask of one class alone, and the [text] without these rules. */
    class Found(val classes: NetClasses, val text: String)

    /**
     * Finds the rules about equal lengths in [text] that a class can say. One that has another before it which it wins over stays a rule,
     * as does one for nets that go by another class. Null where there is none.
     */
    fun foundIn(text: String): Found? {
        val blocks = RuleBlocks(text).read().filter { it.head == "rule" }
        val own = all.toSet()
        val taken = ArrayList<RuleBlock>()
        var now = classes
        for (block in blocks) {
            val body = text.substring(block.start, block.end)
            if (body in own) {
                taken += block
                continue
            }
            val changed = classWith(body, now.classes)
            if (changed != null) {
                taken += block
                now = now.copy(classes = now.classes + (changed.name to changed))
            } else if ("skew" in block.words) {
                break
            }
        }
        if (taken.isEmpty()) return null
        val left = taken.asReversed().fold(text) { rest, block ->
            val end = (block.end until rest.length).firstOrNull { !rest[it].isWhitespace() } ?: rest.length
            rest.removeRange(block.start, end)
        }
        return Found(now, left.trimEnd() + "\n")
    }

    /** The class that the rule [body] is about, with what that asks of it; null where the rule is about anything else too. */
    private fun classWith(body: String, all: Map<String, NetClass>): NetClass? {
        val constraint = skewIn(body) ?: return null
        val most = constraint.limits.most ?: return null
        val name = CONDITION.find(body)?.let { match -> match.groupValues.drop(1).first { it.isNotEmpty() } }
        val group = all[name]?.takeIf { before(it.name).isEmpty() } ?: return null
        return group.equalLengths.with(constraint, most)?.let { group.copy(equalLengths = it) }
    }

    /** What the rule [body] asks of skew, where that is a most for all layers and there is nothing else in the rule. */
    private fun skewIn(body: String): Constraint? {
        val rule = RuleFile.read("(version 1)\n$body") { LayerSet.NONE }.takeIf { it.faults.isEmpty() }?.rules?.singleOrNull()
        val isPlain = rule != null && rule.severity == null && rule.layerText.isEmpty()
        return rule?.constraints?.singleOrNull()
            ?.takeIf { isPlain && it.kind == ConstraintKind.SKEW && it.limits.least == null && it.limits.wanted == null }
    }

    /** This with [most] as the limit that [constraint] is about; null where the other one is not of the same measure. */
    private fun EqualLengths.with(constraint: Constraint, most: Int): EqualLengths? {
        if (isOn && isInTime != constraint.isTime) return null
        fun EqualLengths.Limit.changed() = if (constraint.isTime) copy(delay = most, isOn = true) else copy(length = most, isOn = true)
        val changed = copy(isInTime = constraint.isTime, followsChains = isOn && followsChains)
        return if (constraint.isWithinPairs) changed.copy(inPairs = inPairs.changed()) else changed.copy(all = all.changed())
    }

    private companion object {
        const val MILLIMETRE = 1e6
        const val PICOSECOND = 1e6

        /** What a text in a condition can't have in it. A question mark stands for any letter there. */
        val UNFIT = Regex("""['"\\]""")

        fun call(name: String) = "A.hasNetclass('${name.replace(UNFIT, "?")}')"

        /** A condition that asks for one class by its name, and for nothing else. */
        val CONDITION = Regex(
            """\(\s*condition\s+"\s*A\.(?:hasNetclass\(\s*'([^'*?]+)'\s*\)|NetClass\s*==\s*'([^'*?]+)')\s*"\s*\)""",
            RegexOption.IGNORE_CASE,
        )
    }
}
