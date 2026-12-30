package dittotrace.nets

import dittotrace.drawing.Color

/** The net classes of a design, and how nets come to be in them. */
data class NetClasses(
    val default: NetClass = NetClass.DEFAULT,
    val classes: Map<String, NetClass> = emptyMap(),

    /** The names of classes that labels on a net give it, by the name of the net. */
    val labels: Map<String, Set<String>> = emptyMap(),
    val patterns: List<NetPattern> = emptyList(),

    /** Colours for single nets. */
    val netColors: Map<String, Color> = emptyMap(),

    /** The class of each chain of nets, by the name of the chain. */
    val chainClasses: Map<String, String> = emptyMap(),

    /** The net class that the nets of a chain have, by the name of the chain. */
    val chainNetClasses: Map<String, String> = emptyMap(),
) {
    /** This with another pattern. One for a bus is one for each net in it. */
    fun withPattern(pattern: String, className: String): NetClasses {
        val added = LinkedHashSet(patterns)
        forEachBusMember(pattern) { added += NetPattern(it, className) }
        return if (added.size == patterns.size) this else copy(patterns = added.toList())
    }

    /** This with what is said of nets below the sheet path [old] said of those below [new]. */
    fun withRenamedPath(old: String, new: String): NetClasses {
        if (old.isEmpty() || old == new) return this
        return renamed { if (it.startsWith(old)) new + it.removePrefix(old) else it }
    }

    fun withRenamedNets(names: Map<String, String>): NetClasses = if (names.isEmpty()) this else renamed { names[it] ?: it }

    private fun renamed(name: (String) -> String): NetClasses = copy(
        patterns = patterns.map { pattern ->
            pattern.net?.let { pattern.naming(name(it)) } ?: pattern.copy(pattern = name(pattern.pattern))
        },
        netColors = netColors.entries.associate {
            name(it.key) to
                it.value
        },
    )
}

/**
 * Finds what holds for nets by [classes]. [ofChains] are further patterns that chains of nets give, which are no part of the
 * design's own. Sums are shared by all nets of the same classes. An instance is for one thread at a time.
 */
class NetClassFinder(val classes: NetClasses, ofChains: List<NetPattern> = emptyList()) {
    private val patterns = classes.patterns + ofChains
    private val literal = patterns.filter { it.isLiteral }.groupBy({ it.pattern }, { it.className })
    private val general = patterns.filter { !it.isLiteral }
    private val known = HashMap<String, NetClassSum>()
    private val sums = HashMap<Set<String>, NetClassSum>()

    val default: NetClassSum = NetClassSum(listOf(classes.default), classes.default)

    operator fun get(net: String): NetClassSum {
        if (net.isEmpty()) return default
        return known[net] ?: find(net).also { known[net] = it }
    }

    private fun find(net: String): NetClassSum {
        val names = LinkedHashSet(classes.labels[net].orEmpty())
        literal[net]?.let(names::addAll)
        for (pattern in general) if (pattern.className !in names && pattern.matches(net)) names += pattern.className
        return if (names.isEmpty()) ofMembers(net) else sums.getOrPut(names) { sum(names.map(::named)) }
    }

    private fun named(name: String): NetClass = when (name) {
        NetClass.DEFAULT_NAME -> classes.default
        else -> classes.classes[name] ?: NetClass(name, priority = Int.MAX_VALUE - 1)
    }

    /** A bus is in the class that all its nets are in. */
    private fun ofMembers(net: String): NetClassSum {
        var shared: NetClassSum? = null
        var isShared = true
        forEachBusMember(net) { member ->
            if (member == net || !isShared) return@forEachBusMember
            val sum = this[member]
            if (shared == null) {
                shared = sum
            } else if (shared != sum) {
                isShared = false
            }
        }
        return shared?.takeIf { isShared } ?: default
    }

    private fun sum(all: List<NetClass>): NetClassSum {
        val sorted = all.sortedWith(compareBy({ it.priority }, { it.name }))
        val own = sorted.reduce { sum, next -> sum.orElse(next) }
        val full = own.orElseDefault(classes.default)
        return NetClassSum(if (full == own) sorted else sorted + classes.default, full)
    }
}
