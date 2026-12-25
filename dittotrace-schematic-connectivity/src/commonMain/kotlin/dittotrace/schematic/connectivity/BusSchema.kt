package dittotrace.schematic.connectivity

import dittotrace.model.EscapeFor
import dittotrace.model.escaped
import dittotrace.model.unescaped
import dittotrace.nets.BusGroup
import dittotrace.nets.BusVector
import dittotrace.schematic.BusAlias

/** A net of a bus. In `SYS{I2C{SDA SCL}}` the first has the [name] `SYS.I2C.SDA`, the [localName] `SDA` and the [groups] `I2C`. */
data class BusMember(val name: String, val localName: String, val groups: List<String>) {
    /** The name in the bus, without that of the bus itself. */
    val nameInBus: String get() = groups.joinToString("") { "$it." } + localName
}

/** A part of a bus as it was declared: a net, or a bus of its own. */
data class BusPart(val text: String, val kind: Kind, val name: String, val parts: List<BusPart>, val member: Int) {
    enum class Kind { NET, VECTOR, GROUP }
}

/**
 * The nets of a bus in the order it declares them, with those of the buses in it. The members of two vectors go together by
 * their order, and those of two groups by their names. [nameEnd] is where the name of a group ends in its text.
 */
class BusSchema(val isVector: Boolean, val name: String, val nameEnd: Int, val members: List<BusMember>, val parts: List<BusPart>) {
    private val names by lazy(LazyThreadSafetyMode.PUBLICATION) { members.mapTo(HashSet()) { it.name } }

    val isNamedGroup: Boolean get() = !isVector && name.isNotEmpty()

    fun containsMoreThan(other: BusSchema): Boolean = names.size > other.names.size && names.containsAll(other.names)

    /** For each member the one of [other] that it is, or -1. */
    fun membersIn(other: BusSchema): IntArray {
        if (isVector || other.isVector) return IntArray(members.size) { if (it < other.members.size) it else -1 }
        val places = HashMap<Pair<List<String>, String>, ArrayDeque<Int>>()
        other.members.forEachIndexed { i, member -> places.getOrPut(member.groups to member.localName) { ArrayDeque() } += i }
        return IntArray(members.size) { i ->
            places[members[i].groups to members[i].localName]?.removeFirstOrNull() ?: -1
        }
    }

    /** [text], the name of this bus, told apart from others of that name by [number]. */
    fun numbered(text: String, number: Int): String = when {
        number == 0 -> text
        isNamedGroup -> text.replaceRange(nameEnd, nameEnd, "_$number")
        else -> "${text}_$number"
    }

    /** The name of the bus alone, told apart in the same way. */
    fun numberedName(number: Int): String = if (number == 0) name else "${name}_$number"

    override fun equals(other: Any?): Boolean =
        this === other || (other is BusSchema && isVector == other.isVector && name == other.name && members == other.members)

    override fun hashCode(): Int = name.hashCode() * HASH_FACTOR + members.size

    private companion object {
        const val HASH_FACTOR = 31
    }
}

/** Reads the names of buses, where a member can stand for the members of one of the [aliases]. */
class BusSchemas(aliases: List<BusAlias>) {
    private val aliases = aliases.associate { it.name.trim() to it.members }
    private val known = HashMap<String, BusSchema?>()

    /** The bus that [text] names, or null where it names a net. */
    fun parse(text: String): BusSchema? {
        if ('[' !in text && '{' !in text) return null
        return known.getOrPut(text) { Parser().parse(text) }
    }

    private inner class Parser {
        private val members = mutableListOf<BusMember>()
        private val open = HashSet<String>()

        fun parse(text: String): BusSchema? {
            val plain = unescaped(text)
            val vector = BusVector.parse(plain)
            val group = BusGroup.parse(plain)
            return when {
                vector != null -> vectorParts(vector, "", emptyList())?.let { BusSchema(true, forNet(vector.name), 0, members, it) }
                group != null -> nameEnd(text, plain.substring(0, group.nameEnd))?.let { end ->
                    groupParts(group, "", emptyList())?.let { BusSchema(false, forNet(group.name), end, members, it) }
                }
                else -> null
            }
        }

        private fun nameEnd(text: String, name: String): Int? =
            text.indices.find { text[it] == '{' && unescaped(text.substring(0, it)) == name }

        private fun vectorParts(vector: BusVector, prefix: String, groups: List<String>): List<BusPart>? {
            if (vector.size > MOST_MEMBERS) return null
            return vector.members.map { net(it, it, prefix, groups) }.toList()
        }

        private fun groupParts(group: BusGroup, prefix: String, groups: List<String>): List<BusPart>? {
            val inner = if (group.name.isEmpty()) prefix else "$prefix${group.name}."
            val parts = mutableListOf<BusPart>()
            return if (group.members.all { add(it, inner, groups, parts) }) parts else null
        }

        /**
         * Adds what [text] stands for to [parts]; false where an alias would hold itself. Among the other members of an alias
         * its own name is that of a net.
         */
        private fun add(text: String, prefix: String, groups: List<String>, parts: MutableList<BusPart>): Boolean {
            val key = keyOf(text)
            val alias = aliases[key] ?: return part(text, prefix, groups)?.let(parts::add) == true
            if (!open.add(key)) return false
            val inside = alias.filter { it.isNotBlank() }.map { forNet(it.trim()) }
            val hasOthers = inside.any { keyOf(it) != key }
            val isWhole = inside.all { member ->
                if (hasOthers && keyOf(member) == key) {
                    part(member, prefix, groups)?.let(parts::add) == true
                } else {
                    add(member, prefix, groups, parts)
                }
            }
            open -= key
            return isWhole
        }

        private fun keyOf(text: String) = unescaped(text).replace("\\ ", " ").trim()

        private fun part(text: String, prefix: String, groups: List<String>): BusPart? {
            val plain = unescaped(text)
            val vector = BusVector.parse(plain)
            val group = BusGroup.parse(plain)
            return when {
                vector != null -> vectorParts(vector, prefix, groups)?.let {
                    BusPart(text, BusPart.Kind.VECTOR, forNet(vector.name), it, -1)
                }
                group != null -> {
                    val name = forNet(group.name)
                    groupParts(group, prefix, if (name.isEmpty()) groups else groups + name)
                        ?.let { BusPart(text, BusPart.Kind.GROUP, name, it, -1) }
                }
                else -> net(text, plain.replace("\\ ", " "), prefix, groups)
            }
        }

        private fun net(text: String, name: String, prefix: String, groups: List<String>): BusPart {
            members += BusMember(forNet(prefix + name), forNet(name), groups)
            return BusPart(text, BusPart.Kind.NET, "", emptyList(), members.lastIndex)
        }
    }

    private companion object {
        /** A range with more nets than this is a slip of the pen. */
        const val MOST_MEMBERS = 65536

        fun forNet(text: String) = escaped(text, EscapeFor.NET_NAME)
    }
}
