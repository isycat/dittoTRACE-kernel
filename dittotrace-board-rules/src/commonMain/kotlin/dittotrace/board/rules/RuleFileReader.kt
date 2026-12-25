package dittotrace.board.rules

import dittotrace.board.ZoneJoin
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Severity
import dittotrace.syntax.Keywords
import dittotrace.syntax.SyntaxError
import dittotrace.syntax.SyntaxReader
import dittotrace.syntax.Token

/** Reads a rule file, and goes on after a fault to find the others too. */
internal class RuleFileReader(text: String, private val layersNamed: (String) -> LayerSet) {
    private class Mark(val kind: Token, val text: String, val line: Int, val column: Int)

    private val marks = ArrayList<Mark>()
    private var next = 0
    private var mark: Mark
    private val faults = ArrayList<RuleFileFault>()
    private val advice = ArrayList<RuleFileFault>()
    private val rules = ArrayList<Rule>()
    private val componentRules = ArrayList<ComponentClassRule>()
    private var isTooNew = false

    init {
        val bytes = text.encodeToByteArray()
        val reader = SyntaxReader(bytes, Keywords(emptyList()), hasBars = false)
        var at = 0
        var line = 1
        var column = 1
        try {
            do {
                val kind = reader.next()
                while (at < reader.start) {
                    if (bytes[at++].toInt() == '\n'.code) {
                        line++
                        column = 1
                    } else {
                        column++
                    }
                }
                marks += Mark(kind, if (kind == Token.END) "" else reader.text(), line, column)
            } while (kind != Token.END)
        } catch (error: SyntaxError) {
            faults += RuleFileFault(error.reason, error.line, error.column)
            marks += Mark(Token.END, "", error.line, error.column)
        }
        mark = marks[0]
    }

    fun readRules(): RuleFile = readAll("rule", "rule or version") { rules += rule() }

    fun readComponentRules(): RuleFile =
        readAll("assign_component_class", "assign_component_class or version") { componentRules += componentRule() }

    private fun readAll(word: String, expected: String, read: () -> Unit): RuleFile {
        var hasVersion = false
        while (advance() != Token.END) {
            if (hasOpenVariable()) continue
            open()
            if (!hasVersion && mark.text != "version") fault("Missing version statement.")
            hasVersion = true
            when {
                mark.kind == Token.END -> fault(INCOMPLETE)
                mark.kind == Token.WORD && mark.text == "version" -> version()
                mark.kind == Token.WORD && mark.text == word -> read()
                else -> unexpected(expected)
            }
        }
        return RuleFile(rules, componentRules, faults, advice, isTooNew)
    }

    private fun advance(): Token {
        mark = marks[next]
        if (next < marks.lastIndex) next++
        return mark.kind
    }

    private fun fault(message: String, at: Mark = mark, offset: Int = 0) {
        faults += RuleFileFault(message, at.line, at.column + offset)
    }

    /** Takes the word after an opening bracket, which the current mark should be. */
    private fun open(): Token {
        if (mark.kind != Token.OPEN) fault("Missing '('.")
        return advance()
    }

    private fun close() {
        if (advance() != Token.CLOSE) fault(UNCLOSED)
    }

    /** Says that something else was [expected] here, and leaves the list it is in. */
    private fun unexpected(expected: String) {
        fault(if (mark.text.startsWith("\${")) "Unresolved text variable." else "Unrecognized item '${mark.text}'. Expected $expected.")
        var depth = 1
        while (depth > 0 && advance() != Token.END) {
            if (mark.kind == Token.OPEN) depth++
            if (mark.kind == Token.CLOSE) depth--
        }
    }

    /** Whether the current mark holds a variable that no value was put for. A component class looks like one and is none. */
    private fun hasOpenVariable(): Boolean {
        var at = mark.text.indexOf("\${")
        while (at >= 0 && mark.text.startsWith("\${CLASS:", at, ignoreCase = true) && mark.text.indexOf('}', at) > 0) {
            at = mark.text.indexOf("\${", at + 2)
        }
        if (at >= 0) fault("Unresolved text variable", offset = at)
        return at >= 0
    }

    private fun version() = when (advance()) {
        Token.CLOSE -> fault("Missing version number.")
        Token.NUMBER -> {
            isTooNew = (mark.text.takeWhile { it.isDigit() }.toIntOrNull() ?: 0) > NEWEST
            close()
        }
        else -> unexpected("version number")
    }

    private val isName: Boolean get() = mark.kind == Token.WORD || mark.kind == Token.STRING

    /** The name after the word that begins a rule. */
    private fun name(what: String): String {
        advance()
        if (!isName) fault("Missing $what name.")
        hasOpenVariable()
        return mark.text
    }

    /** Reads the lists in a rule with [read], which is given their first words. */
    private inline fun lists(read: (String) -> Unit) {
        while (advance() != Token.CLOSE && mark.kind != Token.END) {
            if (hasOpenVariable()) continue
            if (open() == Token.END) return fault(INCOMPLETE)
            read(mark.text)
        }
        if (mark.kind != Token.CLOSE) fault(UNCLOSED)
    }

    private fun rule(): Rule {
        val name = name("rule")
        val constraints = ArrayList<Constraint>()
        var condition: RuleCondition? = null
        var conditionMark = mark
        var layers: LayerSet? = null
        var layerText = ""
        var severity: Severity? = null
        lists { word ->
            when (word) {
                "constraint" -> constraint(constraints)?.let { constraints += it }
                "condition" -> {
                    conditionMark = marks[next]
                    condition = expression("condition") ?: condition
                }
                "layer" -> {
                    if (layers != null) fault("'layer' keyword already present.")
                    layerText = marks[next].text
                    layers = layers()
                }
                "severity" -> severity = severity()
                else -> unexpected("constraint, condition, or disallow")
            }
        }
        if (condition?.needsPair == true && constraints.any { !it.kind.fits(condition) }) {
            fault("Item 'B' is not available for a single-item constraint in rule '$name'.", conditionMark)
        }
        return Rule(name, constraints, condition, layers ?: LayerSet.ALL, layerText, severity)
    }

    /** Whether a condition that needs a pair makes sense for a constraint of this kind. Lengths know the partner of a net. */
    private fun ConstraintKind.fits(condition: RuleCondition?): Boolean = !isForOne ||
        (
            condition?.namesSecond == false &&
                (this == ConstraintKind.LENGTH || this == ConstraintKind.CHAIN_LENGTH || this == ConstraintKind.SKEW)
            )

    private fun componentRule(): ComponentClassRule {
        val name = name("component class")
        var condition: RuleCondition? = null
        lists { if (it == "condition") condition = expression("condition") ?: condition else unexpected("condition") }
        return ComponentClassRule(name, condition)
    }

    /** The condition in the list that was begun, up to its end. */
    private fun expression(what: String): RuleCondition? {
        advance()
        val isMissing = mark.kind == Token.CLOSE
        if (isMissing) fault("Missing $what expression.")
        if (!isMissing && !isName) unexpected("quoted expression")
        if (!isName) return null
        if (hasOpenVariable()) advance().also { return null }
        val text = mark.text
        val parsed = RuleCondition.parse(text)
        if (parsed.condition == null) fault("Could not parse expression '$text'.")
        parsed.faults.forEach { fault(it.message, offset = it.at) }
        parsed.doubts.forEach { advice += RuleFileFault(it.message, mark.line, mark.column + it.at) }
        if (what == "assertion" && parsed.condition?.needsPair == true) fault("Item 'B' is not available in assertion expressions.")
        close()
        return parsed.condition
    }

    private fun layers(): LayerSet {
        advance()
        val name = mark.text
        val found = when {
            mark.kind == Token.CLOSE -> fault("Missing layer name or type.").let { return LayerSet.ALL_COPPER }
            name == "outer" -> OUTER_COPPER
            name == "inner" -> LayerSet.ALL_COPPER - OUTER_COPPER
            else -> layersNamed(name)
        }
        if (found.isEmpty() && !hasOpenVariable()) fault("Unrecognized layer '$name'.")
        close()
        return found
    }

    private fun severity(): Severity? {
        if (advance() == Token.CLOSE || mark.kind == Token.END) fault("Missing severity name.").also { return null }
        val severity = SEVERITIES[mark.text]
        if (severity == null) unexpected(SEVERITIES.keys.joinToString()) else close()
        return severity
    }

    private fun constraint(others: List<Constraint>): Constraint? {
        advance()
        if (hasOpenVariable()) return null
        val kind = constraintKind() ?: return null
        if (others.any { it.kind == kind }) fault("Rule already has a '${mark.text}' constraint.")
        return when (kind) {
            ConstraintKind.DISALLOW -> banned()
            ConstraintKind.RETURN_PATH -> returnPath()
            ConstraintKind.ZONE_CONNECTION -> zoneJoin()
            ConstraintKind.LEAST_SPOKES -> spokes()
            ConstraintKind.ASSERTION -> Constraint(kind, assertion = expression("assertion"))
            else -> limits(kind)
        }
    }

    private fun constraintKind(): ConstraintKind? {
        val word = mark.text
        val kind = ConstraintKind.find(word)?.takeIf { mark.kind == Token.WORD }
        if (mark.kind == Token.CLOSE || mark.kind == Token.END) {
            fault("Missing constraint type. Expected $KINDS.")
        } else if (kind == null) {
            unexpected(KINDS)
        } else if (word != kind.word && word != THICKNESS) {
            advice += RuleFileFault("The '$word' keyword has been deprecated. Please use '${kind.word}' instead.", mark.line, mark.column)
        }
        return kind
    }

    private fun banned(): Constraint? {
        val banned = HashSet<Banned>()
        while (advance() != Token.CLOSE) {
            if (mark.kind == Token.END) fault(UNCLOSED).also { return null }
            banned += BANNED[mark.text] ?: return null.also { unexpected(BANNED.keys.joinToString()) }
        }
        return Constraint(ConstraintKind.DISALLOW, banned = banned)
    }

    private fun returnPath(): Constraint? {
        var layer = ""
        var net = ""
        while (advance() != Token.CLOSE) {
            if (mark.kind == Token.OPEN) advance()
            if (mark.kind == Token.END) fault(UNCLOSED).also { return null }
            val word = mark.text
            if (word != "layer" && word != "net") {
                unexpected("layer or net")
                continue
            }
            advance()
            if (!isName && mark.kind != Token.NUMBER) fault("Missing $word name.")
            if (word == "layer") layer = mark.text else net = mark.text
            close()
        }
        return Constraint(ConstraintKind.RETURN_PATH, returnLayer = layer, returnNet = net)
    }

    private fun zoneJoin(): Constraint? {
        if (advance() == Token.END) fault(UNCLOSED).also { return null }
        val join = JOINS[mark.text] ?: return null.also { unexpected(JOINS.keys.joinToString()) }
        close()
        return Constraint(ConstraintKind.ZONE_CONNECTION, zoneJoin = join)
    }

    private fun spokes(): Constraint {
        advance()
        val count = if (mark.kind == Token.NUMBER) mark.text.toDoubleOrNull()?.toInt() else null
        if (count == null) unexpected("number") else close()
        return Constraint(ConstraintKind.LEAST_SPOKES, Limits(least = count))
    }

    private fun limits(kind: ConstraintKind): Constraint {
        var constraint = Constraint(kind, Limits())
        while (advance() != Token.CLOSE && mark.kind != Token.END) {
            open()
            when {
                mark.kind == Token.END -> fault(INCOMPLETE)
                mark.text in LIMIT_WORDS -> constraint = constraint.withLimit(mark.text)
                mark.text == "within_diff_pairs" -> {
                    if (kind == ConstraintKind.SKEW) {
                        constraint = constraint.copy(isWithinPairs = true)
                    } else {
                        fault("within_diff_pairs option invalid for constraint type.")
                    }
                    close()
                }
                else -> unexpected("min, max, opt, or within_diff_pairs")
            }
        }
        return constraint
    }

    /** This with the limit that [word] names, which is read. */
    private fun Constraint.withLimit(word: String): Constraint {
        val value = value(word, kind) ?: return this
        val isOfTime = value.unit?.isTime == true
        if (isOfTime && kind.measure != ConstraintKind.Measure.LENGTH_OR_TIME) fault("Time based units not allowed for constraint type.")
        if (!limits.isEmpty && isTime != isOfTime) fault("Mixed units for constraint values.")
        val number = (if (kind.measure == ConstraintKind.Measure.RATIO) value.value * RATIO else value.value).rounded()
        val changed = when (word) {
            "min" -> limits.copy(least = number)
            "opt" -> limits.copy(wanted = number)
            else -> limits.copy(most = number)
        }
        return copy(limits = changed, isTime = isOfTime)
    }

    /** The value after `min`, `opt` or `max`: all up to the end of its list, as one calculation. */
    private fun value(word: String, kind: ConstraintKind): RuleCondition.Calculated? {
        val first = marks[next]
        val text = StringBuilder()
        var depth = 1
        while (advance() != Token.END) {
            if (mark.kind == Token.OPEN) depth++
            if (mark.kind == Token.CLOSE && --depth == 0) break
            hasOpenVariable()
            // The spaces of the file are kept, so that a place in the text is one in the file.
            val gap = if (mark.line == first.line) mark.column - first.column - text.length else 1
            repeat(maxOf(gap, 0)) { text.append(' ') }
            text.append(mark.text)
        }
        if (text.isEmpty()) fault("Missing $word value.").also { return null }
        val units = when (kind.measure) {
            ConstraintKind.Measure.COUNT, ConstraintKind.Measure.RATIO -> RuleUnits.NONE
            ConstraintKind.Measure.DEGREES -> RuleUnits.DEGREES
            else -> RuleUnits.NEEDED
        }
        return RuleCondition.calculate(text.toString(), units).also { value ->
            value.faults.forEach { fault(it.message, first, it.at) }
        }
    }

    private companion object {
        const val NEWEST = 20_200_610
        private val LIMIT_WORDS = setOf("min", "opt", "max")
        const val RATIO = 1000.0
        const val INCOMPLETE = "Incomplete statement."
        const val UNCLOSED = "Missing ')'."
        const val THICKNESS = "text_thickness"
        val KINDS = ConstraintKind.entries.joinToString { it.word }
        val OUTER_COPPER = LayerSet.of(listOf(Layer.FRONT_COPPER, Layer.BACK_COPPER))
        val JOINS = mapOf("solid" to ZoneJoin.SOLID, "thermal_reliefs" to ZoneJoin.SPOKES, "none" to ZoneJoin.NONE)
        val SEVERITIES = mapOf(
            "ignore" to Severity.IGNORED,
            "warning" to Severity.WARNING,
            "error" to Severity.ERROR,
            "exclusion" to Severity.EXCLUDED,
        )
        val BANNED: Map<String, List<Banned>> = mapOf(
            "track" to listOf(Banned.TRACK),
            "via" to listOf(Banned.THROUGH_VIA, Banned.BLIND_VIA, Banned.BURIED_VIA, Banned.MICRO_VIA),
            "through_via" to listOf(Banned.THROUGH_VIA),
            "blind_via" to listOf(Banned.BLIND_VIA),
            "micro_via" to listOf(Banned.MICRO_VIA),
            "buried_via" to listOf(Banned.BURIED_VIA),
            "pad" to listOf(Banned.PAD),
            "zone" to listOf(Banned.ZONE),
            "text" to listOf(Banned.TEXT),
            "graphic" to listOf(Banned.GRAPHIC),
            "hole" to listOf(Banned.HOLE),
            "footprint" to listOf(Banned.FOOTPRINT),
        )
    }
}
