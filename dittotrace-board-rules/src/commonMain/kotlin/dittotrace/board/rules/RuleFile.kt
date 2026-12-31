package dittotrace.board.rules

import dittotrace.model.LayerSet

/** Something wrong in a rule file, at a [line] and [column] counted from one. */
data class RuleFileFault(val message: String, val line: Int, val column: Int) {
    override fun toString(): String = "$message (line $line, column $column)"
}

/** What a rule file says. Where it has [faults] none of its rules should be used, since a rule may say more than was understood. */
class RuleFile(
    val rules: List<Rule>,
    val componentRules: List<ComponentClassRule>,
    val faults: List<RuleFileFault>,
    /** What works but should be written in another way, such as words that newer files spell differently. */
    val advice: List<RuleFileFault>,
    /** Whether the file is of a version that came after this reader. */
    val isTooNew: Boolean,
) {
    companion object {
        /** Reads the rules of a board. [layersNamed] finds the layers that a pattern for their names fits. */
        fun read(text: String, layersNamed: (String) -> LayerSet): RuleFile = RuleFileReader(text, layersNamed).readRules()

        /** Reads the rules that put footprints in component classes. */
        fun readComponentRules(text: String): RuleFile = RuleFileReader(text) { LayerSet.NONE }.readComponentRules()
    }
}
