package dittotrace.outlinefont

/** One font of a TrueType or OpenType file. */
class FontFace private constructor(file: FontTable, private val places: Map<String, Int>, private val sizes: Map<String, Int>) {
    private val whole = file

    private val head = table("head")
    private val acrossHead = table("hhea")
    private val across = table("hmtx")
    private val system = table("OS/2")
    private val characters = CharacterMap(table("cmap"))
    private val glyphCount = table("maxp").u16(4)
    private val advanceCount = acrossHead.u16(34)
    private val shapes = shapes()
    private val definitions = GlyphDefinitions(table("GDEF"))
    private val substitutions = table("GSUB").takeIf { it.size > 0 }?.let { Substitutions(it, definitions) }
    private val positions = table("GPOS").takeIf { it.size > 0 }?.let { Positions(it, definitions) }
    private val kerning = table("kern")

    val unitsPerEm: Int = head.u16(18).takeIf { it > 0 } ?: DEFAULT_UNITS
    val isBold: Boolean = if (system.size > 0) system.u16(62) and 0x20 != 0 else head.u16(44) and 1 != 0
    val isItalic: Boolean = if (system.size > 0) system.u16(62) and 1 != 0 else head.u16(44) and 2 != 0

    /** How heavy the letters are: 400 as usual, 700 where they are bold. */
    val weight: Int = system.u16(4).takeIf { it > 0 } ?: if (isBold) BOLD else REGULAR

    /** The names of the family that the font belongs to, and those of the font itself, in all languages of the file. */
    val families: Set<String> = names(1, 16)
    val ownNames: Set<String> = names(4, 6)

    val embedding: Embedding = embedding()

    /** How far letters go above and below the line. */
    internal val ascent: Int
    internal val descent: Int

    init {
        val heights = listOf(acrossHead.i16(4) to acrossHead.i16(6), system.i16(68) to system.i16(70), system.u16(74) to -system.u16(76))
        val (up, down) = heights.firstOrNull { it != 0 to 0 } ?: (unitsPerEm to 0)
        ascent = up
        descent = down
    }

    /** The height that Windows sets lines apart by. */
    internal val cellHeight: Int = (system.u16(74) + system.u16(76)).takeIf { it > 0 } ?: maxOf(ascent - descent, 1)

    /** Whether the maker of the font lets it be put into other files. */
    enum class Embedding { INSTALLABLE, EDITABLE, PREVIEW_AND_PRINT, RESTRICTED }

    private fun embedding(): Embedding {
        val rights = system.u16(8)
        return when {
            system.size == 0 || rights and 0x200 != 0 -> Embedding.RESTRICTED
            rights and 0xf == 0 -> Embedding.INSTALLABLE
            rights and 0x8 != 0 -> Embedding.EDITABLE
            rights and 0x4 != 0 -> Embedding.PREVIEW_AND_PRINT
            else -> Embedding.RESTRICTED
        }
    }

    private fun table(tag: String): FontTable = places[tag]?.let { whole.part(it, sizes.getValue(tag)) } ?: FontTable.EMPTY

    private fun shapes(): GlyphShapes {
        val compact = table("CFF ")
        if (compact.size > 0) return CompactShapes.of(compact) ?: GlyphShapes { _, _ -> false }
        return TrueTypeShapes(table("loca"), table("glyf"), head.i16(50) == 1, glyphCount) { leftBearing(it) }
    }

    private fun leftBearing(glyph: Int) =
        if (glyph < advanceCount) across.i16(4 * glyph + 2) else across.i16(4 * advanceCount + 2 * (glyph - advanceCount))

    internal fun advance(glyph: Int): Int = across.u16(4 * minOf(glyph, advanceCount - 1))

    internal fun draw(glyph: Int, pen: GlyphPen): Boolean = shapes.draw(glyph, pen)

    private fun names(vararg kinds: Int): Set<String> {
        val table = table("name")
        val texts = table.u16(4)
        return (0 until table.u16(2)).map { 6 + 12 * it }.filter { table.u16(it + 6) in kinds }.mapNotNullTo(LinkedHashSet()) { at ->
            table.text(texts + table.u16(at + 10), table.u16(at + 8), isWide = table.u16(at) != MACINTOSH).ifEmpty { null }
        }
    }

    /** The glyphs that [text] is written with from [start] to [end], in the order that they stand in from left to right. */
    internal fun shape(text: String, start: Int, end: Int): List<ShapedGlyph> {
        val glyphs = ArrayList<ShapedGlyph>(end - start)
        var i = start
        while (i < end) {
            val high = text[i++]
            val isPair = high.isHighSurrogate() && i < end && text[i].isLowSurrogate()
            val code = if (isPair) ((high.code - 0xD800) shl 10) + (text[i++].code - 0xDC00) + 0x10000 else high.code
            val id = characters.glyphOf(code)
            glyphs += ShapedGlyph(id, code, definitions.kindOf(id, code))
        }
        val script = WritingScript.of(glyphs)
        if (script.isJoined) joinLetters(glyphs)
        for (stage in script.stages) substitutions?.apply(glyphs, script.tags, stage)
        glyphs.removeAll { it.isUnseen }
        for (glyph in glyphs) glyph.advance = advance(glyph.id)
        val kerns = positions?.has("kern", script.tags) == true
        positions?.apply(glyphs, script.tags, WritingScript.PLACING)
        if (!kerns) kern(glyphs)
        placeMarks(glyphs, script.isLeftward)
        if (script.isLeftward) glyphs.reverse()
        return glyphs
    }

    /** Marks take no room, and stand where the letters are that they belong to. */
    private fun placeMarks(glyphs: List<ShapedGlyph>, isLeftward: Boolean) {
        val at = IntArray(glyphs.size + 1)
        for ((i, glyph) in glyphs.withIndex()) {
            if (glyph.kind == ShapedGlyph.Kind.MARK) glyph.advance = 0
            at[i + 1] = at[i] + glyph.advance
        }
        val numbers = if (glyphs.any { it.carrier != null }) glyphs.withIndex().associate { (i, glyph) -> glyph to i } else emptyMap()
        for ((i, glyph) in glyphs.withIndex()) {
            val under = numbers[glyph.carrier] ?: continue
            val carrier = glyphs[under]
            glyph.offsetX += carrier.offsetX + if (isLeftward) at[i + 1] - at[under + 1] else at[under] - at[i]
            glyph.offsetY += carrier.offsetY
        }
    }

    /** Moves letters together by the table that fonts had for it before OpenType. */
    private fun kern(glyphs: List<ShapedGlyph>) {
        if (kerning.size == 0 || kerning.u16(0) != 0) return
        var at = 4
        repeat(kerning.u16(2)) {
            val isPlain = kerning.u16(at + 4) and 0xff07 == 1
            if (isPlain) {
                val count = kerning.u16(at + 6)
                for ((left, right) in glyphs.zipWithNext()) {
                    val pair = (left.id.toLong() shl 16) or right.id.toLong()
                    val k = search(count) {
                        val entry = at + 14 + 6 * it
                        ((kerning.u16(entry).toLong() shl 16) or kerning.u16(entry + 2).toLong()).compareTo(pair)
                    }
                    if (k >= 0) left.advance += kerning.i16(at + 14 + 6 * k + 4)
                }
            }
            at += maxOf(kerning.u16(at + 2), 6)
        }
    }

    companion object {
        private const val DEFAULT_UNITS = 1000
        private const val REGULAR = 400
        private const val BOLD = 700
        private const val MACINTOSH = 1
        private const val COLLECTION = "ttcf"
        private val KINDS = setOf("\u0000\u0001\u0000\u0000", "true", "OTTO")

        /** The fonts of a file; none if it is not one of fonts that can be read. */
        fun read(bytes: ByteArray): List<FontFace> {
            val file = FontTable(bytes, 0, bytes.size)
            val starts = if (file.tag(0) ==
                COLLECTION
            ) {
                (0 until minOf(file.u32(8), bytes.size)).map { file.u32(12 + 4 * it) }
            } else {
                listOf(0)
            }
            return starts.filter { file.tag(it) in KINDS }.mapNotNull { start ->
                val records = (0 until file.u16(start + 4)).map { start + 12 + 16 * it }
                val places = records.associate { file.tag(it) to file.u32(it + 8) }
                val sizes = records.associate { file.tag(it) to file.u32(it + 12) }
                if ("cmap" in places && "head" in places && "hmtx" in places) FontFace(file, places, sizes) else null
            }
        }
    }
}
