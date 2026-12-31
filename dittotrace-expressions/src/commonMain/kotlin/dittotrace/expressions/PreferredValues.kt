package dittotrace.expressions

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** The preferred values resistors and capacitors come in, such as E24. */
internal object PreferredValues {
    private val E24 = intArrayOf(
        100, 110, 120, 130, 150, 160, 180, 200, 220, 240, 270, 300, 330, 360, 390, 430, 470, 510, 560, 620, 680, 750, 820, 910,
    )
    private val E192 = intArrayOf(
        100, 101, 102, 104, 105, 106, 107, 109, 110, 111, 113, 114, 115, 117, 118, 120, 121, 123, 124, 126, 127, 129, 130, 132,
        133, 135, 137, 138, 140, 142, 143, 145, 147, 149, 150, 152, 154, 156, 158, 160, 162, 164, 165, 167, 169, 172, 174, 176,
        178, 180, 182, 184, 187, 189, 191, 193, 196, 198, 200, 203, 205, 208, 210, 213, 215, 218, 221, 223, 226, 229, 232, 234,
        237, 240, 243, 246, 249, 252, 255, 258, 261, 264, 267, 271, 274, 277, 280, 284, 287, 291, 294, 298, 301, 305, 309, 312,
        316, 320, 324, 328, 332, 336, 340, 344, 348, 352, 357, 361, 365, 370, 374, 379, 383, 388, 392, 397, 402, 407, 412, 417,
        422, 427, 432, 437, 442, 448, 453, 459, 464, 470, 475, 481, 487, 493, 499, 505, 511, 517, 523, 530, 536, 542, 549, 556,
        562, 569, 576, 583, 590, 597, 604, 612, 619, 626, 634, 642, 649, 657, 665, 673, 681, 690, 698, 706, 715, 723, 732, 741,
        750, 759, 768, 777, 787, 796, 806, 816, 825, 835, 845, 856, 866, 876, 887, 898, 909, 920, 931, 942, 953, 965, 976, 988,
    )
    private val SIZES = listOf(3, 6, 12, 24, 48, 96, 192).associateBy { "E$it" }

    enum class Choice { NEAREST, ABOVE, BELOW }

    /** The value of [series] nearest to [value], or the next above or below it. */
    fun find(value: Double, series: String, choice: Choice): Double? {
        val size = SIZES[if (series.startsWith('e')) "E" + series.drop(1) else series]
        if (size == null || value <= 0.0) return null
        val decade = floor(log10(value)).toInt()
        val wanted = value / 10.0.pow(decade) * 100.0
        val table = if (size <= E24.size) E24 else E192
        val step = table.size / size
        val steps = table.indices step step
        return when (choice) {
            Choice.NEAREST -> scaled(table[steps.minBy { abs(wanted - table[it]) }], decade)
            Choice.ABOVE -> steps.find { table[it] > wanted }?.let { scaled(table[it], decade) } ?: scaled(table[0], decade + 1)
            Choice.BELOW -> steps.findLast { table[it] < wanted }?.let { scaled(table[it], decade) }
                ?: scaled(table[steps.last], decade - 1)
        }
    }

    private fun scaled(value: Int, decade: Int): Double {
        val digits = value / 100.0
        return digits * 10.0.pow(decade)
    }
}
