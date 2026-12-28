package dittotrace.parts.catalogue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The key, the parts and the prices here are made up. */
class LcscTest {
    private val key = LcscKey("made-up", "hidden")

    /** The signature is the one that the example program in LCSC's documentation makes of the same wishes. */
    @Test
    fun callsAreSignedAsLcscWants() {
        val call = Lcsc.search(key, "4.7kΩ 1% a+b~*", "abc", 1798476000, page = 2, most = 10, onlyInStock = true, server = Lcsc.SANDBOX)
        val query = "currency=USD&inStockOnly=true&keyword=4.7k%CE%A9+1%25+a%2Bb%7E*&limit=10&offset=2&returnInformation=All"
        assertEquals("https://sandbox-api.lcsc.com/rest/api/agent/product/v1/keywordsearch?$query", call.address)
        assertEquals("4d9f2ab2cea15d3391bee4534c1140046c5c9b7e87849a9225c8657d0d2b8020", call.headers["signature"])
        assertEquals("made-up", call.headers["key"])
        assertEquals("1798476000", call.headers["timestamp"])
    }

    @Test
    fun theSecretIsNotShown() {
        val shown = "$key" + Lcsc.search(key, "x", "abc", 1)
        assertEquals(false, "hidden" in shown)
    }

    @Test
    fun answersAreRead() {
        val answer = assertNotNull(
            Lcsc.read(
                """
                {"code": 200, "message": "ok", "success": true, "result": {"productCount": 3, "products": [
                  {"lcscProductNumber": "C901", "manufacturer": {"id": 1, "name": "Alpha"}, "manufacturerProductNumber": "TV54",
                   "package": "SMB", "description": "TVS diode SMB", "datasheetURL": "https://example.org/tv54.pdf",
                   "category": {"firstCatalogId": 8, "firstCatalogName": "Circuit Protection", "secondCatalogName": "TVS Diodes"},
                   "isInStock": true, "minimumOrderQuantity": 10, "productPrice": {"currency": "USD", "quantityAvailable": 420,
                   "standardPricing": [{"breakQuantity": 100, "unitPrice": 0.03}, {"breakQuantity": 10, "unitPrice": 0.05}]}},
                  {"lcscProductNumber": "C902", "isInStock": false, "productPrice": null}
                ]}}
                """.trimIndent(),
            ),
        )
        assertNull(answer.refusal)
        assertEquals(3, answer.count)
        val expected = CataloguePart(
            "C901", "Alpha", "TV54", "TVS diode SMB", "Circuit Protection/TVS Diodes", "SMB",
            stock = 420,
            prices = listOf(
                PriceStep(10, 0.05),
                PriceStep(100, 0.03),
            ),
            dataSheet = "https://example.org/tv54.pdf", leastOrder = 10,
        )
        assertEquals(listOf(expected, CataloguePart("C902", stock = 0)), answer.parts)
    }

    @Test
    fun refusalsAreToldFromAnswers() {
        assertEquals("signature mismatch", Lcsc.read("""{"code": 4003, "message": "signature mismatch", "success": false}""")?.refusal)
        assertNull(Lcsc.read("<html>busy</html>"))
        assertNull(Lcsc.read("[]"))
    }
}
