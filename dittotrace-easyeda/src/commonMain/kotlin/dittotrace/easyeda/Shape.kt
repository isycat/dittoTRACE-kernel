package dittotrace.easyeda

import dittotrace.files.Json
import dittotrace.geometry.RealPoint
import dittotrace.syntax.parseDouble

/** A shape as EasyEDA writes it: its kind and then its values, with `~` between them. */
internal class Shape(val whole: String) {
    private val values = whole.split('~')
    val kind: String get() = values[0]

    fun text(i: Int): String = values.getOrElse(i) { "" }

    fun number(i: Int): Double = finite(text(i)) ?: 0.0

    fun point(i: Int): RealPoint = RealPoint(number(i), number(i + 1))

    fun points(i: Int): List<RealPoint> = pointsIn(text(i))

    /** The JSON of a shape that is written as that. It may have a `~` in it. */
    fun json(): Json? = Json.parse(values.drop(1).joinToString("~").substringBeforeLast('}') + "}")
}

internal fun pointsIn(text: String): List<RealPoint> =
    text.split(' ', ',').mapNotNull(::finite).chunked(2).filter { it.size == 2 }.map { (x, y) -> RealPoint(x, y) }

private fun finite(text: String): Double? = parseDouble(text.trim())?.takeIf { it.isFinite() }

/** The text at [path], where EasyEDA may have written `null` for none. */
internal fun Json.Object.said(path: String): String = text(path)?.trim()?.takeIf { it != "null" }.orEmpty()

/** The number at [path], which may be written as a text. */
internal fun Json.Object.amount(path: String): Double = number(path) ?: finite(said(path)) ?: 0.0

internal fun Json.Object.shapes(): List<Shape> = list("shape").filterIsInstance<Json.Text>().map { Shape(it.value) }

/** Counts what could not be read. */
internal class Unread {
    private val counts = LinkedHashMap<String, Int>()

    operator fun plusAssign(what: String) {
        counts[what] = (counts[what] ?: 0) + 1
    }

    fun notices(drawing: String): List<String> = counts.map { (what, count) -> "$what ($count) of the $drawing could not be read." }
}

/** How many millimetres a unit of EasyEDA is: ten thousandths of an inch. */
internal const val UNIT = 0.254
