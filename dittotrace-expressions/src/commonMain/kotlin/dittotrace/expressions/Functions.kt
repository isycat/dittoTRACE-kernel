package dittotrace.expressions

import dittotrace.syntax.formatPlaces
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/** What expressions can ask the program that uses the kernel. */
interface Surroundings {
    /** Seconds since the start of 1970 in UTC. */
    fun now(): Long

    /** How many seconds the user's clock is ahead of UTC at [time]. */
    fun clockOffset(time: Long): Int

    /** A number from 0 up to 1. */
    fun random(): Double

    /** The repository the design is kept in, if it is kept in one. */
    val versionControl: VersionControl? get() = null
}

/** Answers from a repository. A null answer is unknown, and a path is relative to the design. */
interface VersionControl {
    val branch: String?

    fun lastCommit(path: String): Commit?

    fun nearestLabel(pattern: String, anyLabel: Boolean): Label?

    fun isDirty(includingUntracked: Boolean): Boolean

    data class Commit(
        val identifier: String,
        val time: Long,
        val author: String,
        val authorEmail: String,
        val committer: String,
        val committerEmail: String,
    )

    data class Label(val name: String, val distance: Int)
}

internal class Functions(private val surroundings: Surroundings) {
    /** The value of the function called [name]. */
    fun call(name: String, arguments: List<Value>): Value =
        ofSurroundings(name, arguments) ?: ofVersionControl(name, arguments) ?: ofText(name, arguments) ?: ofNumbers(name, arguments)
            ?: throw EvaluationError("Unknown function: $name with ${arguments.size} arguments")

    private fun ofSurroundings(name: String, arguments: List<Value>): Value? = when {
        arguments.isNotEmpty() -> null
        name == "today" -> Value.Number((surroundings.now() / Dates.SECONDS_IN_DAY).toDouble())
        name == "now" -> Value.Number(surroundings.now().toDouble())
        name == "random" -> Value.Number(surroundings.random())
        else -> null
    }

    private fun ofVersionControl(name: String, arguments: List<Value>): Value? = when {
        !name.startsWith("vcs") -> null
        !name.startsWith("vcsfile") -> VersionFunctions(surroundings.versionControl, null, arguments).call(name.removePrefix("vcs"))
        arguments.isEmpty() -> null
        else -> VersionFunctions(surroundings.versionControl, arguments[0].toString(), arguments.drop(1)).call(name.removePrefix("vcsfile"))
    }

    private fun ofText(name: String, arguments: List<Value>): Value? {
        if (arguments.isEmpty() || ARGUMENTS.getOrElse(name) { arguments.size } != arguments.size) return null
        return when (name) {
            "datestring" -> {
                val text = arguments[0].toString()
                Value.Number((Dates.parse(text) ?: throw EvaluationError("Invalid date format: $text")).toDouble())
            }
            "if" -> if (arguments[0].number != 0.0) arguments[1] else arguments[2]
            "concat" -> if (arguments.size < 2) null else Value.Text(arguments.joinToString(""))
            "enearest", "eup", "edown" -> preferred(name, arguments)
            else -> (changedText(name, arguments.map { it.toString() }) ?: written(name, arguments))?.let { Value.Text(it) }
        }
    }

    /** A text made of other ones. */
    private fun changedText(name: String, texts: List<String>): String? {
        val text = texts[0]
        fun mark() = texts[1].firstOrNull() ?: ' '
        return when (name) {
            "upper" -> text.map { it.uppercaseChar() }.joinToString("")
            "lower" -> text.map { it.lowercaseChar() }.joinToString("")
            "beforefirst" -> text.substringBefore(mark())
            "beforelast" -> text.substringBeforeLast(mark(), "")
            "afterfirst" -> text.substringAfter(mark(), "")
            "afterlast" -> text.substringAfterLast(mark())
            "replace" -> if (texts[1].isEmpty()) text else text.replace(texts[1], texts[2])
            else -> null
        }
    }

    /** A number written out in some way. */
    private fun written(name: String, arguments: List<Value>): String? {
        fun number() = arguments[0].number
        fun style(usual: String) = arguments.getOrNull(1)?.toString() ?: usual
        return when (name) {
            "weekdayname" -> Dates.weekday(number().toInt())
            "format", "fixed" -> formatted(number(), arguments.getOrNull(1)?.let { it.numberOrNull()?.toInt() } ?: 2)
            "currency" -> style("$") + formatPlaces(number(), 2)
            "dateformat" -> Dates.format(number().toInt(), style("ISO"))
            "timeformat" -> {
                val time = number().toLong()
                Dates.formatTime(time + surroundings.clockOffset(time), style("ISO"))
            }
            else -> null
        }
    }

    private fun formatted(value: Double, places: Int): String =
        if (places in 0..MOST_PLACES) formatPlaces(value, places) else throw EvaluationError("Cannot write $places decimal places")

    private fun preferred(name: String, arguments: List<Value>): Value? {
        if (arguments.size > 2) return null
        val series = arguments.getOrNull(1)?.toString() ?: "E24"
        val choice = when (name) {
            "enearest" -> PreferredValues.Choice.NEAREST
            "eup" -> PreferredValues.Choice.ABOVE
            else -> PreferredValues.Choice.BELOW
        }
        return Value.Number(
            PreferredValues.find(arguments[0].number, series, choice) ?: throw EvaluationError("Invalid E-series: $series"),
        )
    }

    private fun ofNumbers(name: String, arguments: List<Value>): Value? {
        if (arguments.isEmpty()) return null
        val numbers = arguments.map { it.number }
        val x = numbers[0]
        val result = when (name) {
            "sum" -> numbers.sum()
            "min" -> numbers.min()
            "max" -> numbers.max()
            "avg" -> numbers.sum() / numbers.size
            "round" -> {
                val scale = 10.0.pow(numbers.getOrElse(1) { 0.0 }.toInt())
                roundedAwayFromZero(x * scale) / scale
            }
            else -> if (numbers.size == 2) {
                ofTwo(name, x, numbers[1])
            } else if (numbers.size == 1) {
                ofOne(name, x)
            } else {
                null
            }
        }
        return result?.let { Value.Number(it) }
    }

    private fun ofTwo(name: String, x: Double, y: Double): Double? = when (name) {
        "pow" -> x.pow(y)
        "shunt" -> if (x + y > 0.0) x * y / (x + y) else 0.0
        else -> null
    }

    private fun ofOne(name: String, x: Double): Double? = when (name) {
        "abs" -> abs(x)
        "floor" -> floor(x)
        "ceil" -> ceil(x)
        "sqrt" -> if (x < 0) throw EvaluationError("Square root of negative number") else sqrt(x)
        "db" -> POWER_DECADE * log10(positive(x, name))
        "dbv" -> VOLTAGE_DECADE * log10(positive(x, name))
        "fromdb" -> 10.0.pow(x / POWER_DECADE)
        "fromdbv" -> 10.0.pow(x / VOLTAGE_DECADE)
        else -> null
    }

    private fun positive(x: Double, name: String): Double = if (x > 0.0) x else throw EvaluationError("$name() argument must be positive")

    private companion object {
        /** How many arguments the functions take that take no other number of them. */
        val ARGUMENTS = mapOf(
            "datestring" to 1,
            "if" to 3,
            "weekdayname" to 1,
            "upper" to 1,
            "lower" to 1,
            "beforefirst" to 2,
            "beforelast" to 2,
            "afterfirst" to 2,
            "afterlast" to 2,
            "replace" to 3,
        )
        const val MOST_PLACES = 1000

        /** The decibels for ten times the power or the voltage. */
        const val POWER_DECADE = 10.0
        const val VOLTAGE_DECADE = 20.0
    }
}
