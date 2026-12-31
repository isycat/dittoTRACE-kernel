package dittotrace.syntax

/** Bytes written one after another. */
class ByteSink(capacity: Int = FIRST_ROOM) {
    private var bytes = ByteArray(capacity)

    var size: Int = 0
        private set

    fun byte(value: Int) {
        if (size == bytes.size) grow(1)
        bytes[size++] = value.toByte()
    }

    fun bytes(source: ByteArray, from: Int = 0, to: Int = source.size) {
        if (size + to - from > bytes.size) grow(to - from)
        source.copyInto(bytes, size, from, to)
        size += to - from
    }

    /** Appends [text], every character of which is below 128. */
    fun ascii(text: String) {
        for (c in text) byte(c.code)
    }

    /** Takes away all bytes from [start] on, and gives them. */
    fun cut(start: Int): ByteArray = bytes.copyOfRange(start, size).also { size = start }

    private fun grow(by: Int) {
        bytes = bytes.copyOf(maxOf(bytes.size * 2, size + by))
    }

    fun toByteArray(): ByteArray = bytes.copyOf(size)

    override fun toString(): String = bytes.decodeToString(0, size)
}

/** What [write] writes, as text. */
internal inline fun written(write: ByteSink.() -> Unit): String = ByteSink(NUMBER_ROOM).apply(write).toString()

/** [value] with six significant digits, as C writes a number with `%g`. */
fun formatSixDigits(value: Double): String = written { significant(value, SIX_DIGITS) }

internal const val NUMBER_ROOM = 32

/** [value] / 10^[places] as KiCad's files hold a length: every digit it has and no zeros at its end. */
fun formatUnits(value: Int, places: Int): String = written { fixed(value.toLong(), places) }

/** [value] with ten significant digits, as KiCad's files hold an angle. */
fun formatTenDigits(value: Double): String = written { significant(value, TEN_DIGITS) }

/** [value] as KiCad's files hold a plain number: ten significant digits, or sixteen places where it is tiny. */
fun formatNumber(value: Double): String = written { number(value) }

internal fun ByteSink.number(value: Double) {
    val size = kotlin.math.abs(value)
    when {
        size >= LAST_TEN_DIGIT_VALUE -> ascii(value.toString().replace("E", "e+"))
        size != 0.0 && size <= TINY -> places(value, TINY_PLACES)
        else -> significant(value, TEN_DIGITS)
    }
}

private const val FIRST_ROOM = 1 shl 12
internal const val TEN_DIGITS = 10
internal const val SIX_DIGITS = 6
private const val TINY = 0.0001
private const val TINY_PLACES = 16

/** Ten digits would round a value past this one to infinity. */
private const val LAST_TEN_DIGIT_VALUE = 1.7976931345e308

/** The [value] with this many [places] after the point, half of the last rounded to even. */
fun formatPlaces(value: Double, places: Int): String {
    val short = written { places(value, places) }
    if (!value.isFinite()) return short
    val text = if (value == 0.0 && 1 / value < 0) "-0" else short
    val point = text.indexOf('.').let { if (it < 0) text.length else it }
    return if (places == 0) text else text.substring(0, point) + "." + text.drop(point + 1).padEnd(places, '0')
}
