package dittotrace.settings.format

import dittotrace.board.rules.ConstraintKind
import dittotrace.drawing.format.Entries
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter

private const val RULES = "rules"
internal const val OWN_WORDS = "kicad rules"
private const val WITHIN_PAIRS = " within pairs"
private const val TO = ".."
private const val ANYTHING = "any"
private const val LAYER = "layer"
private const val NET = "net"
private const val NOTE = "note"

/** Writes the rules of a `.kicad_dru` file, in the words of KiCad where it says something that there are no others for. */
fun YamlWriter.rules(file: String?) {
    if (file == null) return
    val rules = rulesOf(file) ?: return text(OWN_WORDS, file.replace("\r\n", "\n"))
    list(RULES, rules) { item { rule(it) } }
}

private fun YamlWriter.rule(rule: RuleEntry) {
    rule.name?.let { text("rule", it) }
    rule.condition?.let { text("when", it) }
    rule.layer?.let { text("on", it) }
    rule.severity?.let { text("severity", it) }
    for (kind in ConstraintKind.entries) limit(kind, rule.limits[kind] ?: continue)
    if (rule.note.isNotEmpty()) text(NOTE, rule.note)
}

private fun YamlWriter.limit(kind: ConstraintKind, limit: RuleLimit) {
    val key = LIMITS.getValue(kind)
    when (limit) {
        is RuleLimit.Range -> text(key, text(kind, limit))
        is RuleLimit.Words -> if (kind ==
            ConstraintKind.DISALLOW
        ) {
            texts(key, limit.words, isKeptEmpty = true)
        } else {
            text(key, limit.words[0])
        }
        is RuleLimit.ReturnPath -> section(key) {
            text(LAYER, limit.layer)
            text(NET, limit.net)
        }
    }
}

/** The limits as `least .. wanted .. most`. One alone is the least or the most, by the [kind]. */
private fun text(kind: ConstraintKind, limit: RuleLimit.Range): String {
    val (least, wanted, most) = limit
    val isMostAlone = kind in MOST_ALONE
    val text = when {
        wanted.isNotEmpty() -> "$least $TO $wanted $TO $most".trim()
        least.isEmpty() && most.isEmpty() -> ANYTHING
        most.isEmpty() -> if (isMostAlone) "$least $TO" else least
        least.isEmpty() -> if (isMostAlone) most else "$TO $most"
        else -> "$least $TO $most"
    }
    return if (limit.isWithinPairs) text + WITHIN_PAIRS else text
}

/** Reads a list of rules as the rule file of KiCad that says the same. */
fun YamlNode.rules(): String = ruleFile(list { rule(Entries(it)) })

private fun rule(entries: Entries): RuleEntry {
    fun text(key: String) = entries.take(key)?.text()
    val name = text("rule")
    val severity = entries.take("severity")
    if (severity != null && severity.text() !in SEVERITIES) severity.fail("This can be ${SEVERITIES.joinToString()}")
    val limits = KINDS.mapNotNull { (key, kind) -> entries.take(key)?.let { kind to limit(kind, it) } }.toMap()
    val rule = RuleEntry(name, text("when"), text("on"), severity?.text(), limits, text(NOTE).orEmpty())
    entries.finish()
    return rule
}

private fun limit(kind: ConstraintKind, node: YamlNode): RuleLimit = when (kind) {
    ConstraintKind.DISALLOW -> RuleLimit.Words(node.texts().onEach { if (it !in FORBIDDEN.values) node.notOneOf(FORBIDDEN.values, it) })
    ConstraintKind.ZONE_CONNECTION ->
        RuleLimit.Words(listOf(node.text().also { if (it !in ZONE_JOINS.values) node.notOneOf(ZONE_JOINS.values, it) }))
    ConstraintKind.ASSERTION -> RuleLimit.Words(listOf(node.text()))
    ConstraintKind.RETURN_PATH -> {
        val entries = Entries(node)
        RuleLimit.ReturnPath(entries.text(LAYER), entries.text(NET)).also { entries.finish() }
    }
    else -> range(kind, node)
}

private fun YamlNode.notOneOf(words: Collection<String>, word: String): Nothing =
    fail("'$word' is not understood here. It can be ${words.joinToString()}")

@Suppress("MagicNumber")
private fun range(kind: ConstraintKind, node: YamlNode): RuleLimit.Range {
    val text = node.text()
    val isWithinPairs = text.endsWith(WITHIN_PAIRS)
    val limits = text.removeSuffix(WITHIN_PAIRS)
    val parts = limits.split(TO).map { it.trim() }
    return when {
        limits == ANYTHING -> RuleLimit.Range("", "", "", isWithinPairs)
        parts.size == 3 -> RuleLimit.Range(parts[0], parts[1], parts[2], isWithinPairs)
        parts.size == 2 -> RuleLimit.Range(parts[0], "", parts[1], isWithinPairs)
        parts.size > 3 || limits.isBlank() -> node.fail("Limits are written as: least .. wanted .. most")
        kind in MOST_ALONE -> RuleLimit.Range("", "", limits, isWithinPairs)
        else -> RuleLimit.Range(limits, "", "", isWithinPairs)
    }
}
