package dittotrace.parts.catalogue

import dittotrace.files.Json
import dittotrace.packing.sha256
import dittotrace.syntax.SyntaxError

/** What LCSC gives a customer to ask it with. It answers only calls from network addresses that the customer has told it. */
class LcscKey(val key: String, internal val secret: String) {
    // The secret stays out of logs.
    override fun toString() = "LcscKey($key)"
}

/** A call for the host to make with GET. */
data class SupplierCall(val address: String, val headers: Map<String, String>)

/** What LCSC answered: the [parts], of [count] that fit in all. If it refused, [refusal] is what it says about that. */
data class LcscAnswer(val parts: List<CataloguePart>, val count: Int, val refusal: String?)

/** Asks LCSC for parts and reads its answers, as its documentation of December 2026 has them. */
object Lcsc {
    /** Answers with made up parts, for trying things out. */
    const val SANDBOX = "https://sandbox-api.lcsc.com"
    const val PRODUCTION = "https://api.lcsc.com"

    private const val SEARCH = "/rest/api/agent/product/v1/keywordsearch"
    private const val OK = 200

    /**
     * The call that looks for [text], which can be words or a number of LCSC or of the maker. The host gives a [nonce], a random text that
     * is another each time, and the time as [seconds] since 1970, of which LCSC takes only those of the last minute.
     */
    fun search(
        key: LcscKey,
        text: String,
        nonce: String,
        seconds: Long,
        page: Int = 1,
        most: Int = 30,
        onlyInStock: Boolean = false,
        server: String = PRODUCTION,
    ): SupplierCall {
        val wishes = mapOf(
            "currency" to "USD",
            "inStockOnly" to onlyInStock.toString(),
            "keyword" to text,
            "limit" to most.toString(),
            "offset" to page.toString(),
            "returnInformation" to "All",
        )
        // They are signed in the order of their names, which is the one they have here.
        val query = wishes.entries.joinToString("&") { "${encoded(it.key)}=${encoded(it.value)}" }
        val signature = sha256("key=${key.key}&nonce=$nonce&secret=${key.secret}&timestamp=$seconds&$query".encodeToByteArray())
        val headers = mapOf("key" to key.key, "nonce" to nonce, "timestamp" to seconds.toString(), "signature" to signature)
        return SupplierCall("$server$SEARCH?$query", headers + ("accept" to "application/json"))
    }

    /** Reads the answer to [search]. Null where it is none of LCSC. */
    fun read(text: String): LcscAnswer? {
        val answer = try {
            Json.parse(text) as? Json.Object
        } catch (_: SyntaxError) {
            null
        }
        val code = answer?.whole("code") ?: return null
        if (code != OK || answer.flag("success") == false) return LcscAnswer(emptyList(), 0, answer.text("message") ?: "$code")
        val parts = answer.list("result.products").filterIsInstance<Json.Object>().mapNotNull(::part)
        return LcscAnswer(parts, answer.whole("result.productCount") ?: parts.size, null)
    }

    private fun part(product: Json.Object): CataloguePart? {
        val number = product.text("lcscProductNumber")?.ifEmpty { null } ?: return null
        val steps = product.list("productPrice.standardPricing").filterIsInstance<Json.Object>().mapNotNull { step ->
            step.number("unitPrice")?.let { PriceStep(step.whole("breakQuantity") ?: 1, it) }
        }
        return CataloguePart(
            number,
            maker = product.text("manufacturer.name").orEmpty(),
            makerNumber = product.text("manufacturerProductNumber").orEmpty(),
            description = product.text("description").orEmpty(),
            category = CATEGORIES.mapNotNull { name -> product.text("category.$name")?.ifEmpty { null } }.joinToString("/"),
            case = product.text("package").orEmpty(),
            stock = product.whole("productPrice.quantityAvailable") ?: if (product.flag("isInStock") == false) 0 else null,
            prices = steps.sortedBy { it.from },
            dataSheet = product.text("datasheetURL").orEmpty(),
            leastOrder = product.whole("minimumOrderQuantity")?.coerceAtLeast(1) ?: 1,
        )
    }

    private val CATEGORIES = listOf("firstCatalogName", "secondCatalogName", "thirdCatalogName")

    /** Written as forms are, where a space is a plus. */
    private fun encoded(text: String) = text.encodeToByteArray().joinToString("") { byte ->
        when (val c = byte.toUByte().toInt().toChar()) {
            in 'a'..'z', in 'A'..'Z', in '0'..'9', in "*-._" -> "$c"
            ' ' -> "+"
            else -> "%" + byte.toHexString().uppercase()
        }
    }
}
