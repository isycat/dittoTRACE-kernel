package dittotrace.simulation

/** A source written as SPICE does, such as `sin(0 1 60)`: its [type], and its constant [value] or else its [parameters]. */
class PlainSource private constructor(val type: ModelType, val value: String, val parameters: String) {
    /** The pins of the model, joined in order to the symbol's pins with these [numbers]. */
    fun pinText(numbers: List<String>): String = Model(type).apply { joinInOrder(numbers) }.pinText()

    companion object {
        /** Reads [text] for a source of the letter [device]; null where it is no function of a source or its values do not fit. */
        fun parse(device: String, text: String): PlainSource? {
            val words = text.split('(', ')', ' ').filter { it.isNotEmpty() }
            val function = words.firstOrNull()?.uppercase() ?: return null
            val type = ModelType.entries.find { it.item == device && it.function == function } ?: return null
            if (type.function == "DC" && words.size == 2) return PlainSource(type, words[1], "")
            val model = Model(type)
            try {
                words.drop(1).forEachIndexed { i, word -> model.setValue(i, word, Notation.SPICE) }
            } catch (_: ModelProblem) {
                return null
            }
            return PlainSource(type, "", model.parameterText())
        }
    }
}
