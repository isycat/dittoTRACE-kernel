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

    private fun ofVersionControl(name: String, arguments: List<Value>): Value? {
        if (!name.startsWith("vcs")) return null
        val repository = surroundings.versionControl
        val isOfFile = name.startsWith("vcsfile")
        if (isOfFile && arguments.isEmpty()) return null
        val rest = if (isOfFile) arguments.drop(1) else arguments
        fun commit() = repository?.lastCommit(if (isOfFile) arguments[0].toString() else ".")
        fun flag(index: Int) = rest.getOrNull(index)?.let { numberOrNull(it) != 0.0 && numberOrNull(it) != null } ?: false
        fun label() = repository?.nearestLabel(rest.getOrNull(0)?.toString().orEmpty(), flag(1))
        val most = when (name.removePrefix("vcsfile").removePrefix("vcs")) {
            "identifier", "commitdate", "dirty" -> 1
            "nearestlabel", "labeldistance", "dirtysuffix" -> 2
            else -> 0
        }
        if (rest.size > most) return null
        val answer = when (name.removePrefix(if (isOfFile) "vcsfile" else "vcs")) {
            "identifier" -> commit()?.identifier?.take(
                rest.getOrNull(0)?.let {
                    numberOrNull(it)
                }?.toInt()?.coerceAtLeast(0) ?: Int.MAX_VALUE,
            )
            "author" -> commit()?.author
            "authoremail" -> commit()?.authorEmail
            "committer" -> commit()?.committer
            "committeremail" -> commit()?.committerEmail
            "commitdate" -> commit()?.let {
                Dates.format((it.time / Dates.SECONDS_IN_DAY).toInt(), rest.getOrNull(0)?.toString() ?: "ISO")
            }
            else -> if (isOfFile) {
                return null
            } else {
                when (name) {
                    "vcsbranch" -> repository?.branch
                    "vcsnearestlabel" -> label()?.name
                    "vcslabeldistance" -> (label()?.distance ?: 0).toString()
                    "vcsdirty" -> if (repository?.isDirty(flag(0)) == true) "1" else "0"
                    "vcsdirtysuffix" -> return Value.Text(
                        if (repository?.isDirty(flag(1)) == true) rest.getOrNull(0)?.toString() ?: "-dirty" else "",
                    )
                    else -> return null
                }
            }
        }
        return Value.Text(if (answer.isNullOrEmpty()) "<unknown>" else answer)
    }

    private fun ofText(name: String, arguments: List<Value>): Value? {
        val first = arguments.getOrNull(0) ?: return null
        fun text(index: Int) = arguments[index].toString()
        fun mark() = text(1).firstOrNull() ?: ' '
        fun places() = arguments.getOrNull(1)?.let { numberOrNull(it)?.toInt() } ?: 2
        val result = when (name to arguments.size) {
            "datestring" to 1 -> return Value.Number(
                (Dates.parse(text(0)) ?: throw EvaluationError("Invalid date format: ${text(0)}")).toDouble(),
            )
            "if" to 3 -> return if (first.number != 0.0) arguments[1] else arguments[2]
            "weekdayname" to 1 -> Dates.weekday(first.number.toInt())
            "upper" to 1 -> text(0).map { it.uppercaseChar() }.joinToString("")
            "lower" to 1 -> text(0).map { it.lowercaseChar() }.joinToString("")
            "beforefirst" to 2 -> text(0).substringBefore(mark())
            "beforelast" to 2 -> text(0).substringBeforeLast(mark(), "")
            "afterfirst" to 2 -> text(0).substringAfter(mark(), "")
            "afterlast" to 2 -> text(0).substringAfterLast(mark())
            "replace" to 3 -> if (text(1).isEmpty()) text(0) else text(0).replace(text(1), text(2))
            else -> when (name) {
                "format", "fixed" -> formatted(first.number, places())
                "currency" -> (arguments.getOrNull(1)?.toString() ?: "$") + formatPlaces(first.number, 2)
                "dateformat" -> Dates.format(first.number.toInt(), arguments.getOrNull(1)?.toString() ?: "ISO")
                "timeformat" -> {
                    val time = first.number.toLong()
                    Dates.formatTime(time + surroundings.clockOffset(time), arguments.getOrNull(1)?.toString() ?: "ISO")
                }
                "concat" -> if (arguments.size < 2) return null else arguments.joinToString("")
                "enearest", "eup", "edown" -> return preferred(name, arguments)
                else -> return null
            }
        }
        return Value.Text(result)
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
        "db" -> 10.0 * log10(positive(x, name))
        "dbv" -> 20.0 * log10(positive(x, name))
        "fromdb" -> 10.0.pow(x / 10.0)
        "fromdbv" -> 10.0.pow(x / 20.0)
        else -> null
    }

    private fun positive(x: Double, name: String): Double = if (x > 0.0) x else throw EvaluationError("$name() argument must be positive")

    private fun numberOrNull(value: Value): Double? = when (value) {
        is Value.Number -> value.value
        is Value.Text -> parseWhole(value.value)
    }

    private companion object {
        const val MOST_PLACES = 1000
    }
}
