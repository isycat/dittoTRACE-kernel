package dittotrace.easyeda

import dittotrace.board.Pad
import dittotrace.files.Json
import dittotrace.model.LibraryId
import kotlin.random.Random

/** Reads all that there is for one part from the `result` of an answer. */
internal class PartReader(private val result: Json.Object, private val library: String, private val random: Random) {
    private val head = result["dataStr.head.c_para"] as? Json.Object ?: Json.Object(emptyMap())

    /** What the part is called, by whom it is made and so on: some of these names are written in two ways. */
    private fun fact(name: String) = head.said(name).ifEmpty { head.said("BOM_$name") }

    fun read(): EasyEdaPart? {
        val drawing = result["packageDetail.dataStr"] as? Json.Object ?: return null
        val number = listOf(result.said("lcsc.number"), fact("Supplier Part")).firstNotNullOfOrNull(EasyEda::numberIn) ?: return null
        val title = result.said("packageDetail.title").ifEmpty { head.said("package") }.ifEmpty { number }
        val source = LibraryId(library, LibraryId.repaired(title))
        val unread = Unread()
        val reader = FootprintReader(drawing, unread, random)
        val footprint = reader.footprint(source, "$title, drawn by EasyEDA for $number of LCSC")
        val units = result.list("subparts").filterIsInstance<Json.Object>().ifEmpty { listOf(result) }
            .mapNotNull { it["dataStr"] as? Json.Object }
        val name = head.said("name").ifEmpty { result.said("title") }.ifEmpty { number }
        val facts = PartFacts(
            LibraryId(library, LibraryId.repaired(name)),
            prefix = head.said("pre").trimEnd('?').ifEmpty { "U" },
            value = fact("Manufacturer Part").ifEmpty { name },
            footprint = source,
            description = result.said("description"),
            dataSheet = drawing.said("head.c_para.link").takeIf { it.endsWith(".pdf", ignoreCase = true) }.orEmpty(),
            others = mapOf(
                "LCSC" to number,
                "MPN" to fact("Manufacturer Part"),
                "Manufacturer" to fact("Manufacturer").replace(CHINESE, ""),
            ),
        )
        val unreadOfSymbol = Unread()
        val symbol = SymbolReader(facts, unreadOfSymbol).symbol(units)
        val pads = footprint.pads.filter(Pad::canHaveNumber).mapTo(HashSet()) { it.number }
        val lost = symbol?.pins.orEmpty().map { it.number }.filter { it !in pads }.distinct()
        val notices = unread.notices("footprint") + unreadOfSymbol.notices("symbol") +
            if (lost.isEmpty()) emptyList() else listOf("The footprint has no pads for these pins of the symbol: ${lost.joinToString()}.")
        return EasyEdaPart(number, symbol, footprint, reader.model(), notices)
    }

    private companion object {
        /** Makers are written as in `TI(德州仪器)`. */
        val CHINESE = Regex("""\s*\([^)]*[\u4e00-\u9fff][^)]*\)$""")
    }
}
