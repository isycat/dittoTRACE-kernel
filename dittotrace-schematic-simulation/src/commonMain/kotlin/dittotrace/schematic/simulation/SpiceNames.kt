package dittotrace.schematic.simulation

import dittotrace.drawing.Markup
import dittotrace.drawing.parseMarkup
import dittotrace.model.unescaped

/** The name of a [net] as SPICE can read it. Ground is ground on every sheet. */
internal fun spiceName(net: String): String {
    val text = unescaped(net)
    val name = buildString { appendPlain(parseMarkup(text), text) }.map { if (it in REFUSED) '_' else it }.joinToString("")
    val local = name.substringAfterLast('/')
    val isGround = local == "0" || local.equals("gnd", ignoreCase = true)
    val isLocalSlash = '/' in unescaped(net.substringAfterLast('/')) || name.endsWith("//$local")
    if (isGround && !isLocalSlash) return local
    return if (name.startsWith("//")) "/root/${name.substring(2)}" else name
}

private fun StringBuilder.appendPlain(parts: List<Markup>, text: String) {
    for (part in parts) {
        when (part) {
            is Markup.Run -> append(text, part.start, part.end)
            is Markup.Group -> {
                if (part.kind == Markup.Kind.OVERBAR) append('~')
                appendPlain(part.parts, text)
            }
        }
    }
}

private const val REFUSED = "%(),[]<>~ "

/** Gives each name once: one that is taken gets a number. */
internal class FreshNames {
    private val used = HashSet<String>()
    private val next = HashMap<String, Int>()

    fun fresh(name: String): String {
        if (used.add(name)) return name
        var number = next[name] ?: 1
        while (!used.add("$name#$number")) number++
        next[name] = number + 1
        return "$name#$number"
    }
}
