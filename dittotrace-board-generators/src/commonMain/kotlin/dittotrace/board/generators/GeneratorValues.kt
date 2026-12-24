package dittotrace.board.generators

import dittotrace.board.Generator
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import kotlin.math.roundToInt

/** In a millimetre. */
internal const val NANOMETRES = 1e6

internal fun Int.asNumber() = Generator.Number(this / NANOMETRES)

internal fun Generator.number(name: String): Double? = (values[name] as? Generator.Number)?.value

/** A length that is in millimetres in the file. */
internal fun Generator.length(name: String): Int? = number(name)?.let { (it * NANOMETRES).roundToInt() }

internal fun Generator.flag(name: String): Boolean? = (values[name] as? Generator.Flag)?.value

internal fun Generator.text(name: String): String? = (values[name] as? Generator.Text)?.text

internal fun Generator.place(name: String): Point? = (values[name] as? Generator.Place)?.at

internal fun Generator.path(name: String): Polyline? = (values[name] as? Generator.Path)?.line
