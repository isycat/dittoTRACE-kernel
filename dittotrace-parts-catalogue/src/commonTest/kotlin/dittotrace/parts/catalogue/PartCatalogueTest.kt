package dittotrace.parts.catalogue

import dittotrace.library.search.LibraryEntry
import dittotrace.library.search.LibraryIndex
import dittotrace.model.LibraryId
import dittotrace.parts.AssemblyHouse
import dittotrace.parts.catalogue.CataloguePart.Readiness
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** All parts, numbers and prices here are made up. */
class PartCatalogueTest {
    private val table = """
        lcsc,category,subcategory,mfr,package,joints,manufacturer,basic,preferred,description,datasheet,stock,price,Min Order Qty
        101,Resistors,Chip Resistor,RA0603-4K7,0603,2,Alpha,1,0,"100mW 4.7kΩ 75V ±1% 0603 Chip Resistor",,50000,"[{""qFrom"": 1, ""qTo"": 199, ""price"": 0.002}, {""qFrom"": 200, ""qTo"": null, ""price"": 0.001}]",20
        102,Resistors,Chip Resistor,RB0603-4K7,0603,2,Beta,0,0,"100mW 4.7kΩ 75V ±5% 0603",,90000,"[{""qFrom"": 1, ""price"": 0.0005}]",20
        103,Resistors,Chip Resistor,RA0402-4K7,0402,2,Alpha,1,0,"62.5mW 4.7kΩ 50V ±1% 0402",,10,"[{""qFrom"": 1, ""price"": 0.001}]",20
        104,Resistors,Chip Resistor,RA0603-47K,0603,2,Alpha,1,0,"100mW 47kΩ ±1% 0603",,50000,[],20
        105,Amplifiers,Operational Amplifier,LM358DR,SOIC-8,8,Gamma,0,1,"Dual operational amplifier SOIC-8",https://example.org/lm358.pdf,3000,"[{""qFrom"": 1, ""price"": 0.1}]",1
        106,Capacitors,Ceramic Capacitors,CA0603-104,C0603,2,Alpha,1,0,"50V 100nF X7R ±10% 0603",,7,"[{""qFrom"": 1, ""price"": 0.01}]",1
    """.trimIndent()
    private val catalogue = checkNotNull(readCatalogue(table, "LCSC", "2026-12-27"))

    private fun numbers(text: String, wish: PartWish = PartWish()) = catalogue.search(text, wish).map { it.part.number }

    @Test
    fun valuesAreFoundByWhatTheyMean() {
        assertEquals(listOf("C101", "C102", "C103"), numbers("4k7"))
        assertEquals(numbers("4k7"), numbers("4.7kΩ"))
        assertEquals(numbers("4k7"), numbers("4700R"))
        assertEquals(numbers("4k7"), numbers("4.7kohm"))
        assertEquals(listOf("C101"), numbers("4k7 0603 1%"))
        assertEquals(listOf("C106"), numbers("0.1uF"))
        assertEquals(listOf("C106"), numbers("100n x7r"))
        assertEquals(emptyList(), numbers("7k"))
        // A voltage is no resistance.
        assertEquals(emptyList(), numbers("4k7V"))
    }

    @Test
    fun wordsAndNumbersAreFoundToo() {
        assertEquals(listOf("C105"), numbers("dual operational"))
        assertEquals(listOf("C105"), numbers("lm358"))
        assertEquals(listOf("C102"), numbers("beta 0603"))
        assertEquals("C104", numbers("c104").first())
        assertEquals(catalogue.parts.size, numbers("").size)
    }

    @Test
    fun whatIsInStockAndReadyComesFirst() {
        // Of 103 there are only ten, and 102 is cheaper than 101 but has to be put on a machine for a fee.
        assertEquals(listOf("C101", "C102", "C103"), numbers("4k7", PartWish(100)))
        assertEquals(listOf("C101", "C102"), numbers("4k7", PartWish(100, onlyInStock = true)))
        assertEquals(listOf("C102"), numbers("4k7", PartWish(readiness = setOf(Readiness.EXTENDED))))
        assertEquals(listOf("C103"), numbers("4k7", PartWish(case = "Resistor_SMD:R_0402_1005Metric")))
    }

    @Test
    fun pricesFollowTheAmount() {
        val part = assertNotNull(catalogue.find("c101"))
        assertEquals(20 * 0.002, assertNotNull(part.costOf(5)), 1e-9)
        assertEquals(200 * 0.001, assertNotNull(part.costOf(200)), 1e-9)
        assertEquals(0.0, part.costOf(0))
        assertNull(assertNotNull(catalogue.find("C104")).costOf(5))
        val steps = listOf(PriceStep(1, 0.0022), PriceStep(200, 0.0019))
        assertEquals(steps, readPrices("1-199:0.0022,200-:0.0019"))
        assertEquals(listOf(PriceStep(1, 0.5)), readPrices("$0.5"))
        assertEquals(emptyList(), readPrices("[{"))
        assertEquals(emptyList(), readPrices("on request"))
    }

    @Test
    fun tablesOfOtherSuppliersAreRead() {
        val other =
            assertNotNull(readCatalogue("MPN;Manufacturer;Stock;Price\nABC-1;Delta;1,200;0.3\n;Delta;1;1\n", "Delta", "", mark = ';'))
        assertEquals(CataloguePart("ABC-1", "Delta", "ABC-1", stock = 1200, prices = listOf(PriceStep(1, 0.3))), other.parts.single())
        assertNull(readCatalogue("Name,Stock\nABC,1\n", "", ""))
    }

    @Test
    fun aPartIsFoundByTheNumberOfItsMaker() {
        assertEquals("C105", catalogue.find(" lm358dr ")?.number)
        assertNull(catalogue.find("LM358"))
    }

    @Test
    fun fieldsSayWhatTheHouseNeeds() {
        val part = assertNotNull(catalogue.find("C105"))
        val shared = mapOf("MPN" to "LM358DR", "Manufacturer" to "Gamma", "Datasheet" to "https://example.org/lm358.pdf")
        assertEquals(mapOf("LCSC" to "C105") + shared, part.fieldsFor(AssemblyHouse.JLCPCB))
        assertEquals(shared, part.fieldsFor(AssemblyHouse.PCBWAY))
        assertEquals(shared, part.fieldsFor(AssemblyHouse.JLCPCB, isFromHouse = false))
    }

    @Test
    fun casesAreToldFromTheirManyNames() {
        for ((first, second) in listOf(
            "R_0603_1608Metric" to "0603",
            "C0603" to "LED_0603_1608Metric",
            "SOIC-8_3.9x4.9mm_P1.27mm" to "SOP-8",
            "SOT-23" to "SOT-23-3",
            "D_SOD-123" to "SOD-123",
            "SOT-23" to "SOT-23(TO-236)",
        )) {
            assertEquals(PartCase.Likeness.SAME, PartCase.compare(first, second), "$first $second")
        }
        assertEquals(PartCase.Likeness.DIFFERENT, PartCase.compare("R_0603_1608Metric", "0402"))
        assertEquals(PartCase.Likeness.UNKNOWN, PartCase.compare("MyPart", "SOT-23"))
        assertEquals(PartCase.Likeness.UNKNOWN, PartCase.compare("SOT-23-5", "SOT-23"))
        assertEquals(PartCase.Likeness.UNKNOWN, PartCase.compare("", "0402"))
    }

    private fun symbol(library: String, name: String, pins: Int = 2, filter: String = "", vararg fields: Pair<String, String>) =
        LibraryEntry(LibraryEntry.Kind.SYMBOL, LibraryId(library, name), pins = pins, filters = listOf(filter), fields = mapOf(*fields))

    private fun footprint(library: String, name: String, pins: Int = 2) =
        LibraryEntry(LibraryEntry.Kind.FOOTPRINT, LibraryId(library, name), pins = pins)

    private val finder = DrawingFinder(
        LibraryIndex(
            listOf(
                symbol("Device", "R", filter = "R_*"),
                symbol("Device", "C", filter = "C_*"),
                symbol("Amplifier", "LM358", 8, "SOIC*"),
                symbol("Amplifier", "LM35", 3),
                symbol("MCU", "STM32G030F6Px", 20, "TSSOP*"),
                symbol("Mine", "Chip", 2, "R_*", "LCSC" to "C104"),
                footprint("Resistor_SMD", "R_0402_1005Metric"),
                footprint("Resistor_SMD", "R_0603_1608Metric"),
                footprint("Capacitor_SMD", "C_0603_1608Metric"),
                footprint("Package_SO", "SOIC-8_3.9x4.9mm_P1.27mm", 8),
                footprint("Package_SO", "SOIC-14_3.9x8.7mm_P1.27mm", 14),
            ),
        ),
    )

    private fun drawings(part: CataloguePart) = finder.find(part).let { Triple(it.symbol?.id?.name, it.footprint?.id?.name, it.certainty) }

    private fun drawings(number: String) = drawings(assertNotNull(catalogue.find(number)))

    @Test
    fun librariesHaveDrawingsForParts() {
        assertEquals(Triple("R", "R_0603_1608Metric", Certainty.USUAL), drawings("C101"))
        assertEquals(Triple("R", "R_0402_1005Metric", Certainty.USUAL), drawings("C103"))
        assertEquals(Triple("Chip", "R_0603_1608Metric", Certainty.NAMED), drawings("C104"))
        assertEquals(Triple("LM358", "SOIC-8_3.9x4.9mm_P1.27mm", Certainty.LIKELY), drawings("C105"))
        assertEquals(Triple("C", "C_0603_1608Metric", Certainty.USUAL), drawings("C106"))
    }

    @Test
    fun whatNoLibraryHasIsNotGuessed() {
        assertEquals(
            Triple("STM32G030F6Px", null, Certainty.LIKELY),
            drawings(CataloguePart("1", makerNumber = "STM32G030F6P6TR", case = "TSSOP-20")),
        )
        assertEquals(Triple(null, null, null), drawings(CataloguePart("2", makerNumber = "XYZ1234", case = "QFN-16")))
        assertEquals(Triple(null, null, null), drawings(CataloguePart("3", category = "Resistor Networks & Arrays", case = "0603")))
        assertEquals("SOIC-8_3.9x4.9mm_P1.27mm", drawings(CataloguePart("4", makerNumber = "XYZ1234", case = "SOP-8", pins = 8)).second)
        assertTrue(finder.find(CataloguePart("5", makerNumber = "LM3")).symbol == null)
    }
}
