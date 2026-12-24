package dittotrace.outlinefont

private const val ALONE = 1
private const val LAST = 2
private const val FIRST = 4
private const val BETWEEN = 8

/** What the letters of a script ask of a font: under which [tags] it knows them, and the features that act on them in turn. */
internal enum class WritingScript(
    private val codes: List<IntRange>,
    vararg tags: String,
    val isLeftward: Boolean = false,
    val isJoined: Boolean = false,
) {
    LATIN(
        listOf(0x41..0x5A, 0x61..0x7A, 0xAA..0xAA, 0xBA..0xBA, 0xC0..0xD6, 0xD8..0xF6, 0xF8..0x2B8, 0x1E00..0x1EFF, 0xFB00..0xFB06),
        "latn",
    ),
    GREEK(listOf(0x370..0x373, 0x375..0x377, 0x37A..0x37D, 0x37F..0x384, 0x386..0x386, 0x388..0x3FF, 0x1F00..0x1FFE), "grek"),
    CYRILLIC(listOf(0x400..0x52F, 0x1C80..0x1C88, 0x2DE0..0x2DFF, 0xA640..0xA69F), "cyrl"),
    ARMENIAN(listOf(0x531..0x58F, 0xFB13..0xFB17), "armn"),
    HEBREW(listOf(0x591..0x5F4, 0xFB1D..0xFB4F), "hebr", isLeftward = true),
    ARABIC(
        listOf(0x600..0x604, 0x606..0x6FF, 0x750..0x77F, 0x8A0..0x8FF, 0xFB50..0xFDFF, 0xFE70..0xFEFC),
        "arab",
        isLeftward = true,
        isJoined = true,
    ),
    THAI(listOf(0xE01..0xE3A, 0xE40..0xE5B), "thai"),
    GEORGIAN(listOf(0x10A0..0x10FF, 0x1C90..0x1CBF, 0x2D00..0x2D2D), "geor"),
    HANGUL(listOf(0x1100..0x11FF, 0x3131..0x318E, 0xAC00..0xD7A3), "hang"),
    KANA(listOf(0x3041..0x3096, 0x309D..0x309F, 0x30A1..0x30FA, 0x30FD..0x30FF, 0x31F0..0x31FF, 0xFF66..0xFF9D), "kana"),
    CHINESE(listOf(0x2E80..0x2FD5, 0x3005..0x3007, 0x3400..0x4DBF, 0x4E00..0x9FFF, 0xF900..0xFAD9, 0x20000..0x3134F), "hani"),
    OTHER(emptyList()),
    ;

    val tags: List<String> = tags.asList() + listOf("DFLT", "dflt", "latn")

    val stages: List<List<Feature>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val side = if (isLeftward) features("rtla rtlm") else features("ltra ltrm")
        if (isJoined) {
            val forms = listOf("isol" to ALONE, "fina" to LAST, "medi" to BETWEEN, "init" to FIRST).map { (tag, form) ->
                listOf(Feature(tag, form))
            }
            listOf(features("ccmp locl") + side) + forms + listOf(features("rlig"), features("calt rclt liga clig mset"))
        } else {
            listOf(features("ccmp locl rlig calt clig liga rclt") + side)
        }
    }

    companion object {
        val PLACING: List<Feature> = features("kern mark mkmk abvm blwm dist")

        private fun features(tags: String) = tags.split(' ').map { Feature(it) }

        /** The script of the first of [glyphs] that has one. */
        fun of(glyphs: List<ShapedGlyph>): WritingScript =
            glyphs.firstNotNullOfOrNull { glyph -> entries.find { script -> script.codes.any { glyph.code in it } } } ?: OTHER
    }
}

/** Letters that join those on both sides, and those that only join the one before them. */
private val JOINING_BOTH = """
    620 626 628 62A-62E 633-63F 640 641-647 649-64A 66E-66F 678-687 69A-6BF 6C1-6C2 6CC 6CE 6D0-6D1 6FA-6FC 6FF 750-758 75C-76A 76D-770 772
    775-777 77A-77F 8A0-8A9 8AF-8B0 8B3-8B8 8BA-8C8
""".codes()
private val JOINING_BEFORE = """
    622-625 627 629 62F-632 648 671-673 675-677 688-699 6C0 6C3-6CB 6CD 6CF 6D2-6D3 6D5 6EE-6EF 759-75B 76B-76C 771 773-774 778-779
    8AA-8AC 8AE 8B1-8B2 8B9
""".codes()

private fun String.codes(): Set<Int> = trim().split(Regex("\\s+")).flatMapTo(HashSet()) { range ->
    val ends = range.split('-').map { it.toInt(16) }
    ends.first()..ends.last()
}

/** Tells each letter whether it stands alone or is the first, the last or one between of those that are written together. */
internal fun joinLetters(glyphs: List<ShapedGlyph>) {
    var before: ShapedGlyph? = null
    for (glyph in glyphs) {
        if (glyph.kind == ShapedGlyph.Kind.MARK || (glyph.isUnseen && !glyph.splits)) continue
        val isJoined = glyph.code in JOINING_BOTH || glyph.code in JOINING_BEFORE
        glyph.forms = if (isJoined) ALONE else 0
        val last = before
        if (isJoined && last != null) {
            last.forms = if (last.forms == LAST) BETWEEN else FIRST
            glyph.forms = LAST
        }
        before = glyph.takeIf { it.code in JOINING_BOTH }
    }
}
