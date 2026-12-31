package dittotrace.schematic

import dittotrace.drawing.Color
import dittotrace.model.Uuid
import dittotrace.model.UuidPath

/**
 * A chain of nets that one signal goes through, by way of parts with two pins. Where [from] and [to] are pins that such parts
 * join, the chain has the nets between them; where they are not, it has [nets].
 */
data class NetChain(
    val name: String,
    val from: End? = null,
    val to: End? = null,
    val netClass: String = "",
    val color: Color = Color.UNSPECIFIED,
    val nets: Set<String> = emptySet(),
) {
    /**
     * A pin by the reference of its symbol and its number. With its id and the [path] of its sheet it is still known when its
     * symbol gets another reference.
     */
    data class End(val reference: String, val number: String, val pin: Uuid? = null, val path: UuidPath? = null)

    companion object {
        fun isName(text: String): Boolean = text.isNotEmpty() && text.none { it in "\"'() " }
    }
}

/** This with another [chain]; null where its name is none or is taken, or another chain has one of its nets. */
fun Schematic.withNetChain(chain: NetChain): Schematic? = when {
    !NetChain.isName(chain.name) || netChains.any { it.name == chain.name || it.nets.any(chain.nets::contains) } -> null
    else -> withNetChains(netChains + chain)
}

/** This without the chain [name], and without what the project says of it. */
fun Schematic.withoutNetChain(name: String): Schematic {
    val classes = settings.netClasses
    val others = classes.copy(chainClasses = classes.chainClasses - name, chainNetClasses = classes.chainNetClasses - name)
    val rest = withNetChains(netChains.filter { it.name != name })
    return if (others == classes) rest else rest.withSettings(settings.copy(netClasses = others))
}

/** This with the chain [old] called [new]; null where there is no such chain, or [new] is no name or is taken. */
fun Schematic.withRenamedNetChain(old: String, new: String): Schematic? {
    if (!NetChain.isName(new) || netChains.none { it.name == old } || netChains.any { it.name == new }) return null
    fun renamed(map: Map<String, String>) = map.mapKeys { if (it.key == old) new else it.key }
    val classes = settings.netClasses
    val others = classes.copy(chainClasses = renamed(classes.chainClasses), chainNetClasses = renamed(classes.chainNetClasses))
    val result = withNetChains(netChains.map { if (it.name == old) it.copy(name = new) else it })
    return if (others == classes) result else result.withSettings(settings.copy(netClasses = others))
}
