package dittotrace.outlinefont

private const val UNICODE = 0
private const val WINDOWS = 3
private const val SYMBOLS = 0
private const val BASIC = 1
private const val FULL = 10
private const val VARIATIONS = 5
private const val PRIVATE_AREA = 0xF000

/** Which glyph a character is drawn with. */
internal class CharacterMap(private val table: FontTable) {
    private val maps = (0 until table.u16(2)).map { i ->
        val at = HEADER + i * RECORD
        Triple(table.u16(at), table.u16(at + 2), table.u32(at + 2 * 2))
    }.filter { table.u16(it.third) in KNOWN_FORMATS }

    private val unicode = maps.filter { (platform, encoding) -> isUnicode(platform, encoding) }
        .maxByOrNull { if (table.u16(it.third) == REACHING_FAR) 1 else 0 }
        ?.third
    private val symbols = maps.find { (platform, encoding) -> platform == WINDOWS && encoding == SYMBOLS }?.third

    /** Some fonts of symbols have a map of letters too that leads nowhere. */
    private val usesSymbols = symbols != null && (unicode == null || PROBES.all { glyph(unicode, it.code) == 0 })

    /** The glyph for the character [code]; 0 where there is none. */
    fun glyphOf(code: Int): Int {
        val at = (if (usesSymbols) symbols else unicode) ?: return 0
        val glyph = glyph(at, code)
        return if (glyph == 0 && usesSymbols && code <= LAST_LATIN) glyph(at, PRIVATE_AREA + code) else glyph
    }

    private fun isUnicode(platform: Int, encoding: Int) = when (platform) {
        UNICODE -> encoding != VARIATIONS
        WINDOWS -> encoding == BASIC || encoding == FULL
        else -> false
    }

    private fun glyph(at: Int, code: Int): Int = when (table.u16(at)) {
        OF_BYTES -> if (code < BYTES) table.u8(at + SHORT_HEADER + code) else 0
        OF_SEGMENTS -> inSegments(at + SHORT_HEADER, code)
        TRIMMED -> {
            val list = at + SHORT_HEADER
            listed(code - table.u16(list), table.u16(list + 2), list + 2 * 2)
        }
        TRIMMED_FAR -> {
            val list = at + LONG_HEADER
            listed(code - table.u32(list), table.u32(list + Int.SIZE_BYTES), list + 2 * Int.SIZE_BYTES)
        }
        else -> inGroups(at + LONG_HEADER, code)
    }

    private fun listed(index: Int, count: Int, at: Int) = if (index in 0 until count) table.u16(at + 2 * index) else 0

    private fun inSegments(at: Int, code: Int): Int {
        val count = table.u16(at) / 2
        val ends = at + 8
        val starts = ends + 2 * count + 2
        val i = search(count) {
            if (table.u16(ends + 2 * it) < code) {
                -1
            } else if (table.u16(starts + 2 * it) > code) {
                1
            } else {
                0
            }
        }
        if (i < 0) return 0
        val offsetAt = starts + 4 * count + 2 * i
        val change = table.u16(starts + 2 * count + 2 * i)
        val offset = table.u16(offsetAt)
        val glyph = if (offset == 0) code else table.u16(offsetAt + offset + 2 * (code - table.u16(starts + 2 * i)))
        return if (glyph == 0) 0 else (glyph + change) and LAST_GLYPH
    }

    private fun inGroups(at: Int, code: Int): Int {
        fun group(i: Int) = at + Int.SIZE_BYTES + GROUP * i
        val i = search(table.u32(at)) {
            if (table.u32(group(it) + Int.SIZE_BYTES) < code) {
                -1
            } else if (table.u32(group(it)) > code) {
                1
            } else {
                0
            }
        }
        return if (i < 0) 0 else table.u32(group(i) + 2 * Int.SIZE_BYTES) + code - table.u32(group(i))
    }

    private companion object {
        const val HEADER = 4
        const val SHORT_HEADER = 6
        const val LONG_HEADER = 12
        const val GROUP = 12
        const val BYTES = 256
        const val LAST_GLYPH = 0xffff

        // The formats of the maps.
        const val OF_BYTES = 0
        const val OF_SEGMENTS = 4
        const val TRIMMED = 6
        const val TRIMMED_FAR = 10
        const val REACHING_FAR = 12
        const val RECORD = 8
        const val LAST_LATIN = 0xff
        const val PROBES = "Aa0 "
        val KNOWN_FORMATS = setOf(OF_BYTES, OF_SEGMENTS, TRIMMED, TRIMMED_FAR, REACHING_FAR)
    }
}
