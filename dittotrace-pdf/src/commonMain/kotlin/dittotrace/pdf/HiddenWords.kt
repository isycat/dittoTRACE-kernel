package dittotrace.pdf

import dittotrace.geometry.Point
import dittotrace.syntax.ByteSink

/**
 * The words of a page as text that readers can search and copy. They are not seen, because the page has the shapes of the letters
 * too: so they look the same everywhere, and no font has to be in the file.
 */
internal class HiddenWords {
    val fonts = ArrayList<HiddenFont>()

    /** Writes [text] at [place], which is given as a matrix, and [size] large. */
    fun write(sink: ByteSink, text: String, place: String, size: Point) {
        val characters = text.characters()
        // The letters all have the same width, so that the whole is as wide as what is drawn.
        val stretch = pdfNumber(size.x.toDouble() / size.y / characters.size * PERCENT)
        sink.ascii("BT 3 Tr $stretch Tz $place Tm\n")
        var font: HiddenFont? = null
        val run = StringBuilder()
        fun flush() {
            if (run.isNotEmpty()) sink.ascii("<$run> Tj\n")
            run.clear()
        }
        for (character in characters) {
            val next = fonts.find { it.has(character) } ?: fonts.lastOrNull()?.takeIf { !it.isFull } ?: HiddenFont().also { fonts += it }
            if (next !== font) {
                flush()
                sink.ascii("/T${fonts.indexOf(next)} ${size.y} Tf\n")
                font = next
            }
            run.append(next.code(character).toString(radix = 16).uppercase().padStart(2, '0'))
        }
        flush()
        sink.ascii("ET\n")
    }

    private companion object {
        const val PERCENT = 100
    }
}

/** The characters of this text. Those that need two units of UTF-16 are kept whole. */
private fun String.characters(): List<String> {
    val all = ArrayList<String>(length)
    var i = 0
    while (i < length) {
        val size = if (this[i].isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()) 2 else 1
        all += substring(i, i + size)
        i += size
    }
    return all
}

/** A font of up to 255 letters that say what they stand for but show nothing. */
internal class HiddenFont {
    private val codes = LinkedHashMap<String, Int>()
    val isFull: Boolean get() = codes.size == MOST

    fun has(character: String): Boolean = character in codes

    fun code(character: String): Int = codes.getOrPut(character) { codes.size + 1 }

    /** The font, whose every letter is the shape numbered [glyph], with the meaning of its codes in [map]. */
    fun description(glyph: Int, map: Int): String {
        val last = codes.size
        return "<< /Type /Font /Subtype /Type3 /FontBBox [0 0 1000 1000] /FontMatrix [0.001 0 0 0.001 0 0] /Resources << >> " +
            "/CharProcs << /g $glyph 0 R >> /Encoding << /Type /Encoding /Differences [1${" /g".repeat(last)}] >> " +
            "/FirstChar 1 /LastChar $last /Widths [${List(last) { "1000" }.joinToString(" ")}] /ToUnicode $map 0 R >>"
    }

    fun unicodeMap(): String {
        val lines = codes.map { (character, code) -> "<${code.toString(radix = 16).uppercase().padStart(2, '0')}> <${character.toHex()}>" }
        val blocks = lines.chunked(MOST_IN_BLOCK).joinToString("\n") { "${it.size} beginbfchar\n${it.joinToString("\n")}\nendbfchar" }
        return "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n/CMapName /Hidden def\n/CMapType 2 def\n" +
            "1 begincodespacerange\n<00> <FF>\nendcodespacerange\n$blocks\nendcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n"
    }

    companion object {
        private const val MOST = 255
        private const val MOST_IN_BLOCK = 100

        /** Says how large a letter is and draws nothing. */
        const val GLYPH: String = "1000 0 0 0 1000 1000 d1"
    }
}
