package dittotrace.strokefont

/**
 * The glyphs of KiCad's stroke font. A glyph is a run of letters in [Page.data], two for each point: first the glyph's left
 * and right edge, then the points of its strokes. A letter stands for its distance from R, in 21sts of the text's size, and
 * a space with an R lifts the pen.
 */
object StrokeGlyphs {
    /** How many characters have a glyph; the first is the space. */
    val count: Int = (PAGES.size - 1) * PAGE_SIZE + PAGES.last().count { it == '\n' } + 1

    private val pages = Array(PAGES.size) { number -> lazy { Page(PAGES[number]) } }

    /** The page that holds the glyph with this [index]; the glyph's number on it is `index and 255`. */
    fun page(index: Int): Page = pages[index / PAGE_SIZE].value

    class Page internal constructor(text: String) {
        val data: ByteArray = text.encodeToByteArray()
        private val starts = IntArray(PAGE_SIZE + 1)

        init {
            var glyph = 0
            for (i in data.indices) if (data[i] == LINE_END) starts[++glyph] = i + 1
            starts[glyph + 1] = data.size + 1
        }

        fun start(index: Int): Int = starts[index and LAST_ON_PAGE]

        /** Where the glyph's letters end. */
        fun end(index: Int): Int = starts[(index and LAST_ON_PAGE) + 1] - 1
    }

    private const val LAST_ON_PAGE = PAGE_SIZE - 1
    private const val LINE_END = '\n'.code.toByte()
}
