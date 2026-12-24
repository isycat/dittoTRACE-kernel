package dittotrace.outlinefont

import dittotrace.drawing.Font
import dittotrace.drawing.FontSource

private const val BOLD_FROM = 600

/** The fonts of the files that a program gives, which are found by the name of their family or by their own. */
class FontLibrary(faces: List<FontFace>) : FontSource {
    private data class Wish(val name: String, val isBold: Boolean, val isItalic: Boolean)

    private val byFamily = grouped(faces) { it.families }
    private val byName = grouped(faces) { it.ownNames }
    private var known: Map<Wish, Font?> = emptyMap()

    override fun find(name: String, isBold: Boolean, isItalic: Boolean): Font? {
        val wish = Wish(name, isBold, isItalic)
        val now = known
        if (wish in now) return now[wish]
        return best(wish)?.let { face ->
            OutlineFont(name, face, isThickened = isBold && !isBold(face), isTilted = isItalic && !face.isItalic)
        }.also { known = now + (wish to it) }
    }

    private fun best(wish: Wish): FontFace? {
        val key = wish.name.lowercase()
        val faces = byFamily[key] ?: byName[key] ?: return null
        val weight = if (wish.isBold) 700 else 400
        return faces.minWith(
            compareBy({ isBold(it) != wish.isBold }, { it.isItalic != wish.isItalic }, { kotlin.math.abs(it.weight - weight) }),
        )
    }

    private fun isBold(face: FontFace) = face.isBold || face.weight >= BOLD_FROM

    private fun grouped(faces: List<FontFace>, names: (FontFace) -> Set<String>) =
        faces.flatMap { face -> names(face).map { it.lowercase() to face } }.groupBy({ it.first }, { it.second })
}
