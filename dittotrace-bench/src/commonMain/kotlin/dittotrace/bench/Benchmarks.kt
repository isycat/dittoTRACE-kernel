package dittotrace.bench

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.measureTime

/**
 * Prints how many milliseconds each operation takes on each design. Of [args], the designs and the operations named are timed, and a
 * number says for how many seconds each of them is.
 */
fun main(args: Array<String>) {
    if (args.firstOrNull() == "auto") return routeAgain(args.drop(1))
    fun isWanted(names: Collection<String>, name: String) = args.none { it in names } || name in args
    val enough = args.firstNotNullOfOrNull { it.toIntOrNull() }?.seconds ?: USUAL_TIME
    val designs = BOARDS.map { it.name }.toSet()
    println("operation\tdesign\tfirst ms\tusual ms\truns")
    for (design in BOARDS.filter { isWanted(designs, it.name) }) {
        for (case in boardCases(design) + ownFormatCases(design) + schematicCases(design) + compareCases(design) + projectCases(design)) {
            if (isWanted(OPERATIONS, case.operation)) println("${case.operation}\t${design.name}\t${case.timed(enough)}")
        }
    }
}

private val USUAL_TIME = 8.seconds

/** Something to time: [prepared] gives a run of it that begins with nothing known, and what it takes to get there is not counted. */
internal class Case(val operation: String, val prepared: () -> () -> Any?) {
    fun timed(enough: Duration): String {
        val start = TimeSource.Monotonic.markNow()
        val times = mutableListOf<Duration>()
        while (times.size < LEAST_RUNS || (times.size < MOST_RUNS && start.elapsedNow() < enough)) {
            val run = prepared()
            var result: Any? = null
            times += measureTime { result = run() }
            checkNotNull(result)
        }
        return "${shown(times.first())}\t${shown(times.drop(times.size / 2).sorted().let { it[it.size / 2] })}\t${times.size}"
    }

    private fun shown(time: Duration): String = (time.inWholeMicroseconds / MICROS).toString()

    private companion object {
        const val LEAST_RUNS = 2
        const val MOST_RUNS = 100
        const val MICROS = 1000.0
    }
}
