package dittotrace.model

import kotlin.random.Random

/** The identity an item keeps for life, in files and between them: 128 bits. */
data class Uuid(val high: Long, val low: Long) : Comparable<Uuid> {
    /** Whether the id was made from the 32-bit time stamp older files hold. */
    val isTimestamp: Boolean get() = low ushr TIMESTAMP_BITS == 0L

    val timestamp: Int get() = low.toInt()

    /** An id made of this one and [other], the same whichever comes first. */
    infix fun xor(other: Uuid): Uuid = Uuid(high xor other.high, low xor other.low)

    /** The id after this one, to replace a second use of the same id with the same result each time. */
    fun next(): Uuid = Uuid(if (low == -1L) high + 1 else high, low + 1)

    override fun compareTo(other: Uuid): Int {
        val first = high.toULong().compareTo(other.high.toULong())
        return if (first != 0) first else low.toULong().compareTo(other.low.toULong())
    }

    override fun toString(): String {
        val text = CharArray(TEXT_LENGTH)
        var at = 0
        for (i in 0 until DIGITS) {
            if (at in DASHES) text[at++] = '-'
            val word = if (i < DIGITS / 2) high else low
            text[at++] = HEX_DIGITS[(word ushr (LAST_SHIFT - i % (DIGITS / 2) * DIGIT_BITS)).toInt() and DIGIT_MASK]
        }
        return text.concatToString()
    }

    /** The eight digits an older file writes for the id. */
    fun timestampText(): String = timestamp.toUInt().toString(HEX).uppercase().padStart(TIMESTAMP_DIGITS, '0')

    companion object {
        val NIL: Uuid = Uuid(0, 0)

        private const val HEX = 16
        private const val HEX_DIGITS = "0123456789abcdef"
        private const val DIGITS = 32
        private const val DIGIT_BITS = 4
        private const val DIGIT_MASK = 15
        private const val LAST_SHIFT = 60
        private const val TEXT_LENGTH = 36
        private const val TIMESTAMP_BITS = 32
        private const val TIMESTAMP_DIGITS = 8
        private val DASHES = intArrayOf(8, 13, 18, 23)

        private const val VERSION_MASK = 0xF000L
        private const val VERSION_4 = 0x4000L
        private const val VARIANT_MASK = 3L shl 62
        private const val VARIANT = 1L shl 63

        fun random(random: Random = Random.Default): Uuid =
            Uuid(random.nextLong() and VERSION_MASK.inv() or VERSION_4, random.nextLong() and VARIANT_MASK.inv() or VARIANT)

        fun ofTimestamp(timestamp: Int): Uuid = Uuid(0, timestamp.toUInt().toLong())

        /** The id [text] spells, a time stamp of up to eight digits included; null where it spells none. */
        fun parse(text: String): Uuid? {
            if (text.length in
                1..TIMESTAMP_DIGITS
            ) {
                return text.toUIntOrNull(HEX)?.takeIf { text[0] != '+' }?.let { ofTimestamp(it.toInt()) }
            }
            val plain = if (text.startsWith('{') && text.endsWith('}')) text.substring(1, text.length - 1) else text
            var high = 0L
            var low = 0L
            var digits = 0
            for ((i, c) in plain.withIndex()) {
                if (c == '-' && plain.length == TEXT_LENGTH && i in DASHES) continue
                val digit = c.digitToIntOrNull(HEX) ?: return null
                if (digits++ < DIGITS / 2) high = high shl DIGIT_BITS or digit.toLong() else low = low shl DIGIT_BITS or digit.toLong()
            }
            return if (digits == DIGITS) Uuid(high, low) else null
        }

        /**
         * The id KiCad gives [name] every time. Items of libraries are matched by it across files, so its value can
         * never change.
         */
        fun ofName(name: String): Uuid {
            var first = NAME_FIRST
            var second = NAME_SECOND
            for (c in codePoints(name)) {
                first = (first xor c.toLong()) * NAME_PRIME
                second = (second xor (c * NAME_SPREAD)).rotateLeft(NAME_TURN)
            }
            return Uuid(first, second.rotateRight(NAME_TAIL_SHIFT))
        }

        private const val NAME_FIRST = -0x340d631b7bdddcdbL
        private const val NAME_SECOND = -0x7bdddcda340d631cL
        private const val NAME_PRIME = 0x100000001b3L
        private const val NAME_SPREAD = -0x61c8864680b583ebL
        private const val NAME_TURN = 13
        private const val NAME_TAIL_SHIFT = 16
    }
}

/** The way to an item through the sheets that hold it, from the outermost in. Shorter ones come first. */
data class UuidPath(val steps: List<Uuid> = emptyList()) : Comparable<UuidPath> {
    operator fun plus(step: Uuid): UuidPath = UuidPath(steps + step)

    operator fun plus(other: UuidPath): UuidPath = UuidPath(steps + other.steps)

    fun endsWith(other: UuidPath): Boolean = steps.size >= other.steps.size && steps.takeLast(other.steps.size) == other.steps

    fun startsWith(other: UuidPath): Boolean = steps.size >= other.steps.size && steps.subList(0, other.steps.size) == other.steps

    /** The rest of the path past [base]; null where the path does not start with it. */
    fun relativeTo(base: UuidPath): UuidPath? = if (startsWith(base)) UuidPath(steps.drop(base.steps.size)) else null

    override fun compareTo(other: UuidPath): Int {
        if (steps.size != other.steps.size) return steps.size.compareTo(other.steps.size)
        for (i in steps.indices) steps[i].compareTo(other.steps[i]).let { if (it != 0) return it }
        return 0
    }

    override fun toString(): String = steps.joinToString("") { "/$it" }

    companion object {
        /** Reads ids with a slash before each. A step that is no id gets a random one, as KiCad does. */
        fun parse(text: String): UuidPath = UuidPath(text.split('/').filter { it.isNotEmpty() }.map { Uuid.parse(it) ?: Uuid.random() })
    }
}
