package dittotrace.drawing

/** The paper a sheet is drawn for. [width] and [height] are in thousandths of an inch, as KiCad holds them. */
@ConsistentCopyVisibility
data class Paper private constructor(val size: Size, val width: Double, val height: Double) {
    /** Sizes of paper lying on their long side, but for [USER], which is any other. */
    enum class Size(val label: String, val width: Double, val height: Double) {
        A5("A5", width = 8268.0, height = 5827.0),
        A4("A4", width = 11693.0, height = 8268.0),
        A3("A3", width = 16535.0, height = 11693.0),
        A2("A2", width = 23386.0, height = 16535.0),
        A1("A1", width = 33110.0, height = 23386.0),
        A0("A0", width = 46811.0, height = 33110.0),
        A("A", width = 11000.0, height = 8500.0),
        B("B", width = 17000.0, height = 11000.0),
        C("C", width = 22000.0, height = 17000.0),
        D("D", width = 34000.0, height = 22000.0),
        E("E", width = 44000.0, height = 34000.0),
        GERBER("GERBER", width = 32000.0, height = 32000.0),
        USER("User", width = 17000.0, height = 11000.0),
        US_LETTER("USLetter", width = 11000.0, height = 8500.0),
        US_LEGAL("USLegal", width = 14000.0, height = 8500.0),
        US_LEDGER("USLedger", width = 17000.0, height = 11000.0),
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
