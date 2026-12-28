package dittotrace.yaml

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid

/** What can stand after a word of a line: how it is written, how it is read, and what the documentation calls it. */
class ValueKind<T : Any>(val label: String, internal val write: LineWriter.(T) -> Unit, internal val read: LineReader.() -> T) {
    /** This, and [other] after it. */
    infix fun <U : Any> and(other: ValueKind<U>): ValueKind<Pair<T, U>> = ValueKind(
        "$label ${other.label}",
        { (first, second) ->
            write(first)
            val writeOther = other.write
            writeOther(second)
        },
        {
            val first = read()
            val readOther = other.read
            first to readOther()
        },
    )

    companion object {
        /** Nothing: the word alone says it. */
        val NONE: ValueKind<Unit> = ValueKind("", {}, {})
        val LENGTH: ValueKind<Int> = ValueKind("length", { length(it) }, { length() })
        val PLACE: ValueKind<Point> = ValueKind("x,y", { point(it) }, { point() })
        val NUMBER: ValueKind<Double> = ValueKind("number", { number(it) }, { number() })
        val WHOLE: ValueKind<Long> = ValueKind("whole number", { whole(it) }, { whole() })
        val COUNT: ValueKind<Int> = ValueKind("whole number", { whole(it.toLong()) }, { count() })
        val ANGLE: ValueKind<Angle> = ValueKind("degrees", { angle(it) }, { angle() })
        val ID: ValueKind<Uuid> = ValueKind("id", { id(it) }, { id() })
        val LAYER: ValueKind<Layer> = ValueKind(
            "layer",
            { word(LayerWords.of(it)) },
            { word().let { LayerWords.find(it) ?: fail("'$it' is no layer") } },
        )

        /** One of [words], each of which stands for something. */
        fun <T : Any> choice(words: Map<String, T>): ValueKind<T> {
            val byValue = words.entries.associate { it.value to it.key }
            return ValueKind(
                words.keys.joinToString("|"),
                { word(byValue.getValue(it)) },
                { word().let { words[it] ?: fail("'$it' is not understood here. It can be ${words.keys.joinToString()}") } },
            )
        }

        /** One of [entries], each by its name in small letters with dashes. */
        fun <T : Enum<T>> choice(entries: List<T>): ValueKind<T> = choice(entries.associateBy { it.name.lowercase().replace('_', '-') })

        private fun LineReader.count(): Int {
            val value = whole()
            return if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else fail("$value is too large")
        }
    }
}

/** Appends [value] as this [kind] of value is written. */
fun <T : Any> LineWriter.write(kind: ValueKind<T>, value: T) {
    val write = kind.write
    write(value)
}

fun <T : Any> LineReader.read(kind: ValueKind<T>): T {
    val read = kind.read
    return read()
}
