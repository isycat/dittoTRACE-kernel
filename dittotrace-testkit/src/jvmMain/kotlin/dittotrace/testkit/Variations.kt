package dittotrace.testkit

import kotlin.reflect.KClass
import kotlin.reflect.KParameter
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible

/** A value where one [property] is another than before, by its class and its name. */
class Variation(val property: String, val value: Any)

/**
 * Values that differ from others in one property. What a property can be is learned from values that were [seen], and then made more
 * unusual where that is easy, so that a test can go through all properties, also those that nobody thought of when it was written.
 */
class Variations {
    private class Property(val parameter: KParameter, val read: (Any) -> Any?)

    private class Shape(val type: KClass<*>, val properties: List<Property>) {
        fun with(value: Any, changed: Property, to: Any?): Any? {
            val constructor = checkNotNull(type.primaryConstructor)
            val all = properties.associate { it.parameter to if (it === changed) to else it.read(value) }
            return runCatching { constructor.callBy(all) }.getOrNull()
        }
    }

    private val shapes = HashMap<KClass<*>, Shape?>()
    private val seen = HashMap<String, LinkedHashSet<Any>>()

    /** The properties that every value seen had as null or empty, so that nothing is known of what they can be. */
    val unknown: Set<String> get() = met - seen.keys

    private val met = HashSet<String>()

    private fun shapeOf(type: KClass<*>): Shape? = shapes.getOrPut(type) {
        val isOwn = type.qualifiedName.orEmpty().startsWith("dittotrace.")
        if (!isOwn || type.java.isEnum || type.isValue) return@getOrPut null
        val constructor = type.primaryConstructor ?: return@getOrPut null
        constructor.isAccessible = true
        val members = type.memberProperties.associateBy { it.name }
        val properties = constructor.parameters.map { parameter ->
            val member = members[parameter.name] ?: return@getOrPut null
            member.isAccessible = true
            Property(parameter) { member.getter.call(it) }
        }
        if (properties.isEmpty()) null else Shape(type, properties)
    }

    private fun nameOf(shape: Shape, property: Property) = "${shape.type.simpleName}.${property.parameter.name}"

    /** Learns that [property], by the names of its class and its own, can be [value]. */
    fun learn(property: String, value: Any) {
        seen.getOrPut(property) { LinkedHashSet() } += value
        learn(value)
    }

    /** Learns from [value] and all that is in it. */
    fun learn(value: Any) {
        when (value) {
            is Map<*, *> -> value.values.forEach { it?.let(::learn) }
            is Iterable<*> -> value.forEach { it?.let(::learn) }
            else -> {
                val shape = shapeOf(value::class) ?: return
                for (property in shape.properties) learnMore(nameOf(shape, property), property.read(value))
            }
        }
    }

    private fun learnMore(name: String, value: Any?) {
        met += name
        if (value == null || value.isEmptyList) return
        seen.getOrPut(name) { LinkedHashSet() }.let { if (it.size < MOST_SEEN) it += value }
        learn(value)
    }

    private val Any.isEmptyList: Boolean get() = (this as? Collection<*>)?.isEmpty() ?: (this as? Map<*, *>)?.isEmpty() ?: false

    /** What kinds of values are in [value]: which properties have something, and which of a few things that is. */
    fun features(value: Any): Set<String> = HashSet<String>().also { addFeatures(value, it) }

    private fun addFeatures(value: Any, features: MutableSet<String>) {
        when (value) {
            is Map<*, *> -> value.values.forEach { if (it != null) addFeatures(it, features) }
            is Iterable<*> -> value.forEach { if (it != null) addFeatures(it, features) }
            else -> {
                val shape = shapeOf(value::class) ?: return
                for (property in shape.properties) {
                    val own = property.read(value)?.takeIf { !it.isEmptyList } ?: continue
                    features += nameOf(shape, property) + if (own is Enum<*> || own is Boolean) " $own" else " ${own::class.simpleName}"
                    addFeatures(own, features)
                }
            }
        }
    }

    /** All that [value] becomes where one property in it is another. */
    fun of(value: Any): Sequence<Variation> {
        val shape = shapeOf(value::class) ?: return emptySequence()
        return shape.properties.asSequence().flatMap { property ->
            val own = property.read(value)
            val name = nameOf(shape, property)
            val others = others(own, name).map { Variation(name, it ?: Null) }
            val inside = own?.let(::inside).orEmpty()
            val isOptional = own != null && property.parameter.type.isMarkedNullable
            val all = others + (if (isOptional) sequenceOf(Variation(name, Null)) else emptySequence()) + inside
            all.mapNotNull { other ->
                shape.with(value, property, other.value.takeIf { it !== Null })?.let { Variation(other.property, it) }
            }
        }
    }

    private object Null

    /** Variations of what is in [own]; of a list those of its first item. */
    private fun inside(own: Any): Sequence<Variation> = when (own) {
        is List<*> -> own.firstOrNull()?.let(::of).orEmpty().map { Variation(it.property, listOf(it.value) + own.drop(1)) }
        is Map<*, *> -> own.entries.firstOrNull { it.value != null }?.let { (key, first) ->
            of(checkNotNull(first)).map { Variation(it.property, own + (key to it.value)) }
        }.orEmpty()
        else -> of(own)
    }

    /** Other values in the place of [own]. */
    private fun others(own: Any?, name: String): Sequence<Any?> {
        val known = seen[name].orEmpty().asSequence().filter { it != own }
        val made: Sequence<Any?> = when (own) {
            is Boolean -> sequenceOf(!own)
            is Int -> sequenceOf(own + ODD)
            is Double -> sequenceOf(own + ODD_PART)
            is String -> sequenceOf(TEXT)
            is Enum<*> -> own.javaClass.enumConstantsOf().filter { it != own }
            is Set<*> -> own.asSequence().map { own - it }
            is List<*> -> if (own.size > 1) sequenceOf(own.dropLast(1), own.reversed()) else emptySequence()
            is Map<*, *> -> own.keys.asSequence().take(1).map { own - it }
            else -> emptySequence()
        }
        return (made + known.take(MOST_TRIED)).distinct()
    }

    private fun Class<*>.enumConstantsOf(): Sequence<Any?> = (enumConstants ?: superclass.enumConstants).asSequence()

    companion object {
        /** A text with all that a format could stumble on. */
        const val TEXT: String = " Ünusual: \"x\" #1 - {a: 'b'}, \\t~{c}"
        private const val ODD = 1_234_500
        private const val ODD_PART = 0.375
        private const val MOST_SEEN = 6
        private const val MOST_TRIED = 3
    }
}
