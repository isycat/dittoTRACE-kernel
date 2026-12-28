package dittotrace.settings.format

import dittotrace.board.rules.ConstraintKind
import dittotrace.syntax.Keywords
import dittotrace.syntax.SyntaxError
import dittotrace.syntax.SyntaxReader
import dittotrace.syntax.Token

/** The rules of a `.kicad_dru` file; null where it has something in it that [RuleEntry] can not hold. */
internal fun rulesOf(text: String): List<RuleEntry>? = if (text.isBlank()) {
    emptyList()
} else {
    try {
        RuleFileParser(text).read()
    } catch (_: UnfitRules) {
        null
    } catch (_: SyntaxError) {
        null
    }
}

private class Mark(val kind: Token, val text: String)

/** Reads a rule file as texts, with its comments. */
private class RuleFileParser(text: String) {
    private val bytes = text.encodeToByteArray()
    private val reader = SyntaxReader(bytes, Keywords(emptyList()), hasBars = false)
    private var past = 0
    private val comments = ArrayList<String>()
    private var mark = next()

    /** The next token. The comments before it are put aside. */
    private fun next(): Mark {
        val kind = reader.next()
        val between = bytes.decodeToString(past, reader.start)
        if ('#' in between) {
            between.lineSequence().map { it.trim() }.filter { it.startsWith('#') }.mapTo(comments) { it.drop(1).removePrefix(" ") }
        }
        past = reader.end
        return Mark(kind, if (kind == Token.END) "" else reader.text())
    }

    private fun advance(): Mark = mark.also { mark = next() }

    private fun take(kind: Token) {
        if (advance().kind != kind) unfit()
    }

    private fun word(): String = advance().also { if (it.kind != Token.WORD) unfit() }.text

    private fun name(): String = advance().also {
        if (it.kind != Token.WORD && it.kind != Token.STRING &&
            it.kind != Token.NUMBER
        ) {
            unfit()
        }
    }.text

    private fun note(): String = comments.joinToString("\n").trimEnd().also { comments.clear() }

    private fun version() {
        take(Token.OPEN)
        if (word() != "version") unfit()
        take(Token.NUMBER)
        take(Token.CLOSE)
    }

    fun read(): List<RuleEntry> {
        // A file can have nothing but comments.
        if (mark.kind != Token.END) version()
        val rules = ArrayList<RuleEntry>()
        while (mark.kind != Token.END) rules += rule()
        val rest = note()
        if (rest.isNotEmpty()) rules += RuleEntry(null, null, null, null, emptyMap(), rest)
        return rules
    }

    /** Reads what is in the lists up to the end of the one they are in. */
    private fun lists(read: (word: String) -> Unit) {
        while (mark.kind == Token.OPEN) {
            advance()
            read(word())
            take(Token.CLOSE)
        }
        // Not taken here, since the comments after it are of what follows.
        if (mark.kind != Token.CLOSE) unfit()
    }

    private fun rule(): RuleEntry {
        take(Token.OPEN)
        if (word() != "rule") unfit()
        val name = name()
        val texts = HashMap<String, String>()
        val limits = HashMap<ConstraintKind, RuleLimit>()
        lists { word ->
            when (word) {
                "constraint" -> {
                    val kind = ConstraintKind.find(word()) ?: unfit()
                    if (limits.put(kind, limit(kind)) != null) unfit()
                }
                "condition", "layer", "severity" -> if (texts.put(word, name()) != null) unfit()
                else -> unfit()
            }
        }
        val note = note()
        take(Token.CLOSE)
        if (texts["severity"]?.let { it in SEVERITIES } == false) unfit()
        return RuleEntry(name, texts["condition"], texts["layer"], texts["severity"], limits, note)
    }

    private fun limit(kind: ConstraintKind): RuleLimit = when (kind) {
        ConstraintKind.DISALLOW -> RuleLimit.Words(words().map { FORBIDDEN[it] ?: unfit() })
        ConstraintKind.ZONE_CONNECTION -> RuleLimit.Words(words().map { ZONE_JOINS[it] ?: unfit() }.also { if (it.size != 1) unfit() })
        ConstraintKind.ASSERTION -> RuleLimit.Words(words().also { if (it.size != 1) unfit() })
        ConstraintKind.RETURN_PATH -> {
            val texts = HashMap<String, String>()
            lists { word -> if ((word != "layer" && word != "net") || texts.put(word, name()) != null) unfit() }
            RuleLimit.ReturnPath(texts["layer"].orEmpty(), texts["net"].orEmpty())
        }
        ConstraintKind.LEAST_SPOKES -> RuleLimit.Range(plainValue(kind, value()), "", "", isWithinPairs = false)
        else -> range(kind)
    }

    private fun words(): List<String> {
        val words = ArrayList<String>()
        while (mark.kind != Token.CLOSE) words += name()
        return words
    }

    private fun range(kind: ConstraintKind): RuleLimit.Range {
        val values = HashMap<String, String>()
        var isWithinPairs = false
        lists { word ->
            when (word) {
                "min", "opt", "max" -> if (values.put(word, plainValue(kind, value())) != null) unfit()
                "within_diff_pairs" -> isWithinPairs = true
                else -> unfit()
            }
        }
        return RuleLimit.Range(values["min"].orEmpty(), values["opt"].orEmpty(), values["max"].orEmpty(), isWithinPairs)
    }

    /** All up to the end of the list, which can be a calculation. */
    private fun value(): String {
        if (mark.kind == Token.STRING) return advance().text.also { if (!MEASURE.matches(it)) unfit() }
        val text = StringBuilder()
        var depth = 0
        while (depth > 0 || mark.kind != Token.CLOSE) {
            if (mark.kind == Token.END || mark.kind == Token.STRING) unfit()
            if (mark.kind == Token.OPEN) depth++
            if (mark.kind == Token.CLOSE) depth--
            if (text.isNotEmpty()) text.append(' ')
            text.append(advance().text)
        }
        return text.toString()
    }
}

private val NUMBER = Regex("-?[0-9]+(\\.[0-9]+)?")

/** What can be written without its quotes. */
private val MEASURE = Regex("-?[0-9]+(\\.[0-9]+)?[a-z]*")

private val ConstraintKind.isInMillimetres: Boolean
    get() = measure == ConstraintKind.Measure.LENGTH || measure == ConstraintKind.Measure.LENGTH_OR_TIME

/** The value as it is written here: millimetres without their unit. */
private fun plainValue(kind: ConstraintKind, value: String): String {
    if (value.isEmpty() || ".." in value || '$' in value) unfit()
    if (!kind.isInMillimetres) return value
    // KiCad does not take a length without a unit.
    if (NUMBER.matches(value)) unfit()
    return value.removeSuffix("mm").trimEnd().takeIf { NUMBER.matches(it) } ?: value
}

private fun fileValue(kind: ConstraintKind, value: String): String =
    if (kind.isInMillimetres && NUMBER.matches(value)) value + "mm" else value

/** The `.kicad_dru` file that has these rules. */
internal fun ruleFile(rules: List<RuleEntry>): String = buildString {
    append("(version 1)\n")
    for (rule in rules) {
        append('\n')
        if (rule.note.isNotEmpty()) for (line in rule.note.lines()) append(if (line.isEmpty()) "#\n" else "# $line\n")
        if (rule.name == null) continue
        append("(rule ").append(quoted(rule.name))
        rule.layer?.let { append("\n\t(layer ").append(quoted(it)).append(')') }
        rule.severity?.let { append("\n\t(severity ").append(it).append(')') }
        rule.condition?.let { append("\n\t(condition ").append(quoted(it)).append(')') }
        for (kind in ConstraintKind.entries) {
            val limit = rule.limits[kind] ?: continue
            append("\n\t(constraint ").append(kind.word)
            append(kind, limit)
            append(')')
        }
        append(")\n")
    }
}

private fun StringBuilder.append(kind: ConstraintKind, limit: RuleLimit) {
    fun part(word: String, value: String) {
        if (value.isNotEmpty()) append(" (").append(word).append(' ').append(value).append(')')
    }
    when (limit) {
        is RuleLimit.ReturnPath -> {
            part("layer", quoted(limit.layer).takeIf { limit.layer.isNotEmpty() }.orEmpty())
            part("net", quoted(limit.net).takeIf { limit.net.isNotEmpty() }.orEmpty())
        }
        is RuleLimit.Words -> for (word in limit.words) append(' ').append(fileWord(kind, word))
        is RuleLimit.Range -> {
            if (kind == ConstraintKind.LEAST_SPOKES) {
                append(' ').append(limit.least)
                return
            }
            part("min", fileValue(kind, limit.least))
            part("opt", fileValue(kind, limit.wanted))
            part("max", fileValue(kind, limit.most))
            if (limit.isWithinPairs) append(" (within_diff_pairs)")
        }
    }
}

private fun fileWord(kind: ConstraintKind, word: String): String = when (kind) {
    ConstraintKind.DISALLOW -> FORBIDDEN.entries.first { it.value == word }.key
    ConstraintKind.ZONE_CONNECTION -> ZONE_JOINS.entries.first { it.value == word }.key
    else -> quoted(word)
}

private fun quoted(text: String): String =
    "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\""
