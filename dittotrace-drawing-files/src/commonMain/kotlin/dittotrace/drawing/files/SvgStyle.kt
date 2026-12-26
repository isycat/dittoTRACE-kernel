package dittotrace.drawing.files

import dittotrace.syntax.parseDouble

/** What of the look of an element goes on to those in it. */
internal data class SvgStyle(
    val isFilled: Boolean = true,
    val isStroked: Boolean = false,
    val strokeWidth: Double = 1.0,
    val isEvenOdd: Boolean = false,
    val isShown: Boolean = true,
    val layer: String = "",
) {
    /** This with what [properties] say. */
    fun with(properties: Map<String, String>): SvgStyle = copy(
        isFilled = properties["fill"]?.let { if (it == INHERIT) isFilled else it != NONE && it != "transparent" } ?: isFilled,
        isStroked = properties["stroke"]?.let { if (it == INHERIT) isStroked else it != NONE && it != "transparent" } ?: isStroked,
        strokeWidth = properties["stroke-width"]?.let(::svgLength) ?: strokeWidth,
        isEvenOdd = properties["fill-rule"]?.let { it == "evenodd" } ?: isEvenOdd,
        isShown = properties["visibility"]?.let { it == "visible" } ?: isShown,
    )

    private companion object {
        const val INHERIT = "inherit"
        const val NONE = "none"
    }
}

/** What style sheets in the file say, by the names they say it of: `path`, `.class` or `#id`. */
internal class SvgSheet(root: XmlElement) {
    private val rules = HashMap<String, Map<String, String>>()

    init {
        for (element in root.all()) {
            if (element.name ==
                "style"
            ) {
                RULE.findAll(COMMENT.replace(element.text, "")).forEach { add(it.groupValues[1], it.groupValues[2]) }
            }
        }
    }

    private fun add(names: String, properties: String) {
        for (name in names.split(',').map { it.trim() }) rules[name] = rules[name].orEmpty() + declarations(properties)
    }

    /** All that is said of [element], the strongest word last. */
    fun of(element: XmlElement): Map<String, String> {
        val found = HashMap(element.attributes)
        rules[element.name]?.let(found::putAll)
        for (name in element.attributes["class"].orEmpty().split(' ')) rules[".$name"]?.let(found::putAll)
        element.attributes["id"]?.let { rules["#$it"] }?.let(found::putAll)
        element.attributes["style"]?.let { found.putAll(declarations(it)) }
        return found
    }

    private fun declarations(text: String): Map<String, String> = text.split(';').filter { ':' in it }
        .associate { it.substringBefore(':').trim() to it.substringAfter(':').substringBefore("!important").trim() }

    private companion object {
        val RULE = Regex("""([^{}]+)\{([^{}]*)\}""")
        val COMMENT = Regex("""/\*[\s\S]*?\*/""")
    }
}

/** A length in the units of the drawing, of which 96 are an inch. Null for one that depends on something else, as a share does. */
internal fun svgLength(text: String): Double? {
    val number = parseDouble(text.trim()) ?: return null
    val unit = text.trim().takeLastWhile { it.isLetter() || it == '%' }
    return UNITS[unit]?.let { number * it }
}

internal const val UNITS_PER_INCH = 96.0
internal const val MM_PER_INCH = 25.4
private val UNITS = mapOf(
    "" to 1.0,
    "px" to 1.0,
    "in" to UNITS_PER_INCH,
    "mm" to UNITS_PER_INCH / MM_PER_INCH,
    "cm" to UNITS_PER_INCH / MM_PER_INCH * 10,
    "pt" to UNITS_PER_INCH / 72,
    "pc" to UNITS_PER_INCH / 6,
)
