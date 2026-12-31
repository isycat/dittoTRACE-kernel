package dittotrace.outlinefont

import dittotrace.drawing.TextRun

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
            system.size == 0 || rights and OUTLINES_KEPT != 0 -> Embedding.RESTRICTED
            rights and RIGHTS == 0 -> Embedding.INSTALLABLE
            rights and EDITABLE != 0 -> Embedding.EDITABLE
            rights and PREVIEW_AND_PRINT != 0 -> Embedding.PREVIEW_AND_PRINT
            else -> Embedding.RESTRICTED
        }
    }

    private fun table(tag: String): FontTable = places[tag]?.let { whole.part(it, sizes.getValue(tag)) } ?: FontTable.EMPTY

    private fun shapes(): GlyphShapes {
        val compact = table("CFF ")
        if (compact.size > 0) return CompactShapes.of(compact) ?: GlyphShapes { _, _ -> false }
        val hasLongLocations = head.i16(50) == 1
        return TrueTypeShapes(table("loca"), table("glyf"), hasLongLocations, glyphCount) { leftBearing(it) }
    }

    /** The first glyphs have an advance and a bearing of two bytes each, and the others only a bearing. */
    private fun leftBearing(glyph: Int) =
        across.i16(if (glyph < advanceCount) 2 * (2 * glyph + 1) else 2 * (2 * advanceCount + glyph - advanceCount))

    internal fun advance(glyph: Int): Int = across.u16(2 * 2 * minOf(glyph, advanceCount - 1))

    internal fun draw(glyph: Int, pen: GlyphPen): Boolean = shapes.draw(glyph, pen)

    private fun names(vararg kinds: Int): Set<String> {
        val table = table("name")
        val texts = table.u16(4)
        return (0 until table.u16(2)).mapNotNullTo(LinkedHashSet()) {
            val at = 6 + 12 * it
            val kind = table.u16(at + 6)
            val length = table.u16(at + 8)
            val start = texts + table.u16(at + 10)
            if (kind in kinds) table.text(start, length, isWide = table.u16(at) != MACINTOSH).ifEmpty { null } else null
        }
    }

    /** The glyphs that [run] is written with, in the order that they stand in from left to right. */
    internal fun shape(run: TextRun): List<ShapedGlyph> {
        val glyphs = ArrayList<ShapedGlyph>(run.end - run.start)
        var i = run.start
        while (i < run.end) {
            val high = run.text[i++]
            val isPair = high.isHighSurrogate() && i < run.end && run.text[i].isLowSurrogate()
            val code = if (isPair) ((high.code - 0xD800) shl 10) + (run.text[i++].code - 0xDC00) + 0x10000 else high.code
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
                val pairs = at + 14
                for ((left, right) in glyphs.zipWithNext()) {
                    val pair = (left.id.toLong() shl 16) or right.id.toLong()
                    val k = search(count) {
                        val entry = pairs + KERN_PAIR * it
                        ((kerning.u16(entry).toLong() shl 16) or kerning.u16(entry + 2).toLong()).compareTo(pair)
                    }
                    if (k >= 0) left.advance += kerning.i16(pairs + KERN_PAIR * k + 2 * 2)
                }
            }
            at += maxOf(kerning.u16(at + 2), KERN_HEADER)
        }
    }

    companion object {
        private const val DEFAULT_UNITS = 1000
        private const val REGULAR = 400
        private const val BOLD = 700
        private const val MACINTOSH = 1
        private const val KERN_HEADER = 6
        private const val KERN_PAIR = 6

        // What the maker of a font allows, in bits.
        private const val PREVIEW_AND_PRINT = 0x4
        private const val EDITABLE = 0x8
        private const val RIGHTS = 0xf
        private const val OUTLINES_KEPT = 0x200
        private const val COLLECTION = "ttcf"
        private val KINDS = setOf("\u0000\u0001\u0000\u0000", "true", "OTTO")

        /** The fonts of a file; none if it is not one of fonts that can be read. */
        fun read(bytes: ByteArray): List<FontFace> {
            val file = FontTable(bytes, 0, bytes.size)
            val starts = if (file.tag(0) == COLLECTION) {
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
