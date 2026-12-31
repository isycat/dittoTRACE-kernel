package dittotrace.drawing

/** The paper a sheet is drawn for. [width] and [height] are in thousandths of an inch, as KiCad holds them. */
@ConsistentCopyVisibility
data class Paper private constructor(val size: Size, val width: Double, val height: Double) {
    /** Sizes of paper lying on their long side, but for [USER], which is any other. */
    enum class Size(val label: String, val width: Double, val height: Double) {
        A5("A5", 8268.0, 5827.0),
        A4("A4", 11693.0, 8268.0),
        A3("A3", 16535.0, 11693.0),
        A2("A2", 23386.0, 16535.0),
        A1("A1", 33110.0, 23386.0),
        A0("A0", 46811.0, 33110.0),
        A("A", 11000.0, 8500.0),
        B("B", 17000.0, 11000.0),
        C("C", 22000.0, 17000.0),
        D("D", 34000.0, 22000.0),
        E("E", 44000.0, 34000.0),
        GERBER("GERBER", 32000.0, 32000.0),
        USER("User", 17000.0, 11000.0),
        US_LETTER("USLetter", 11000.0, 8500.0),
        US_LEGAL("USLegal", 14000.0, 8500.0),
        US_LEDGER("USLedger", 17000.0, 11000.0),
        ;

        companion object {
            fun of(label: String): Size? = entries.find { it.label.equals(label, ignoreCase = true) }
        }
    }

    constructor(size: Size, isPortrait: Boolean = false) :
        this(size, if (isPortrait) size.height else size.width, if (isPortrait) size.width else size.height)

    val isPortrait: Boolean get() = height > width
    val widthInMillimetres: Double get() = width * MM_PER_INCH / MILS_PER_INCH
    val heightInMillimetres: Double get() = height * MM_PER_INCH / MILS_PER_INCH

    /** The width in units of which a thousandth of an inch has [unitsPerMil]. */
    fun widthInUnits(unitsPerMil: Int): Int = (width * unitsPerMil).toInt()

    fun heightInUnits(unitsPerMil: Int): Int = (height * unitsPerMil).toInt()

    fun turned(): Paper = Paper(size, height, width)

    companion object {
        private const val MM_PER_INCH = 25.4
        private const val MILS_PER_INCH = 1000.0
        private const val SMALLEST = 10.0

        /** Paper of a size of its own, in millimetres. */
        fun ofMillimetres(width: Double, height: Double): Paper = Paper(
            Size.USER,
            maxOf(width * MILS_PER_INCH / MM_PER_INCH, SMALLEST),
            maxOf(height * MILS_PER_INCH / MM_PER_INCH, SMALLEST),
        )
    }
}

/** What the title block of a sheet says. */
data class TitleBlock(
    val title: String = "",
    val date: String = "",
    val revision: String = "",
    val company: String = "",
    private val comments: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = this == NONE

    /** Comment [number] of [COMMENTS], counted from one. */
    fun comment(number: Int): String = comments.getOrElse(number - 1) { "" }

    fun withComment(number: Int, text: String): TitleBlock {
        val all = List(COMMENTS) { if (it == number - 1) text else comment(it + 1) }
        return copy(comments = all.dropLastWhile { it.isEmpty() })
    }

    companion object {
        const val COMMENTS: Int = 9
        val NONE: TitleBlock = TitleBlock()
    }
}
