package dittotrace.parts.catalogue

import dittotrace.files.Json
import dittotrace.files.SeparatedText
import dittotrace.syntax.SyntaxError
import dittotrace.syntax.parseDouble

/**
 * Reads parts from a table with titles, as suppliers and users keep them. Which columns there are is told from their usual titles, those
 * of LCSC and of the lists that people keep of what JLCPCB has among them. Null where no column has numbers of parts.
 */
fun readCatalogue(text: String, supplier: String, asOf: String, mark: Char = ','): PartCatalogue? {
    val table = SeparatedText(text, mark)
    val numbers = NUMBERS.filter(table::has).ifEmpty { return null }
    // Some lists leave out the C of the numbers of LCSC. Theirs is the only column with that title.
    val isBare = numbers.first() == "lcsc"
    val parts = table.rows.mapNotNull { row ->
        val number = numbers.firstNotNullOfOrNull { row[it].ifEmpty { null } } ?: return@mapNotNull null
        CataloguePart(
            if (isBare && number.all(Char::isDigit)) "C$number" else number,
            maker = row["Manufacturer", "Brand", "Maker"],
            makerNumber = row["MFR.Part", "MPN", "Manufacturer Part Number", "Mfr. Part #", "mfr"],
            description = row["Description"],
            category = listOf(row["First Category", "Category"], row["Second Category", "Subcategory"]).filter {
                it.isNotEmpty()
            }.joinToString("/"),
            case = row["Package", "Case", "Package / Case"],
            pins = row["Solder Joint", "joints", "Pins"].toIntOrNull(),
            stock = whole(row["Stock", "In Stock", "Quantity Available"]),
            prices = readPrices(row["Price", "Unit Price", "Price (USD)"]),
            readiness = readinessOf(row),
            dataSheet = row["Datasheet"],
            leastOrder = whole(row["Min Order Qty", "Minimum Order", "MOQ"])?.coerceAtLeast(1) ?: 1,
        )
    }
    return PartCatalogue(supplier, asOf, parts)
}

private val NUMBERS = listOf("LCSC Part", "LCSC Part #", "LCSC Part Number", "lcsc", "Supplier Part Number", "Part Number", "MPN")

/** A whole number that may have commas for thousands. */
private fun whole(text: String): Int? = parseDouble(text.replace(",", ""))?.takeIf { it >= 0 && it <= Int.MAX_VALUE }?.toInt()

private fun readinessOf(row: SeparatedText.Row): CataloguePart.Readiness? {
    fun isSet(title: String) = row[title].lowercase() in setOf("1", "true", "yes")
    val kind = row["Library Type"].lowercase()
    return when {
        isSet("basic") || kind.startsWith("bas") -> CataloguePart.Readiness.BASIC
        isSet("preferred") || kind.startsWith("pref") -> CataloguePart.Readiness.PREFERRED
        row["basic"].isNotEmpty() || kind.isNotEmpty() -> CataloguePart.Readiness.EXTENDED
        else -> null
    }
}

/** Reads prices written as `1-199:0.0022,200-:0.0019`, as a list of objects with `qFrom` and `price`, or as a single number. */
internal fun readPrices(text: String): List<PriceStep> {
    val steps = when {
        text.startsWith('[') -> try {
            (Json.parse(text) as? Json.Array)?.items.orEmpty().filterIsInstance<Json.Object>().mapNotNull { step ->
                val price = step.number("price") ?: step.text("price")?.let(::parseDouble) ?: return@mapNotNull null
                PriceStep(step.whole("qFrom") ?: 1, price)
            }
        } catch (_: SyntaxError) {
            emptyList()
        }
        ':' in text -> text.split(',').mapNotNull { step ->
            val price = parseDouble(step.substringAfter(':').trim().removePrefix("$")) ?: return@mapNotNull null
            PriceStep(step.substringBefore(':').substringBefore('-').trim().toIntOrNull() ?: return@mapNotNull null, price)
        }
        else -> listOfNotNull(parseDouble(text.trim().removePrefix("$"))?.let { PriceStep(1, it) })
    }
    return steps.sortedBy { it.from }
}
