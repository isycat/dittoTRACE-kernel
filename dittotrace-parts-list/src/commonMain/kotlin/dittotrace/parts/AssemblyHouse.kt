package dittotrace.parts

/** A company that puts parts on boards: how it knows parts, and the list of parts it asks for. */
data class AssemblyHouse(
    val name: String,
    /** The field with the number that tells the house which part to fit. */
    val numberField: String,
    /** Other names that libraries and other programs give this field, the most telling first. */
    val otherNumberFields: List<String>,
    /** What such a number looks like, where the house gives its own. */
    val numberPattern: Regex?,
    val parts: PartsListOptions,
) {
    val numberFields: List<String> get() = listOf(numberField) + otherNumberFields

    companion object {
        /** Names for the number that the maker of a part gives it. */
        private val MAKER_NUMBERS = listOf(
            "PCBWay_MPN",
            "Mpn",
            "mpn",
            "Manufacturer Part Number",
            "Manufacturer_Part_Number",
            "Mfr. Part #",
            "Mfr. Part No.",
            "Part Number",
        )
        private val MAKERS = listOf("Manufacturer_Name", "Mfr", "MFR", "manufacturer")

        /** JLCPCB fits parts from the stock of LCSC, by the numbers they have there. A part may be on one line of its list only. */
        val JLCPCB: AssemblyHouse = "LCSC".let { number ->
            val others = listOf("LCSC Part #", "LCSC Part", "LCSC Part Number", "LCSC PN", "JLCPCB Part #", "JLCPCB Part", "JLC", "JLCPCB")
            AssemblyHouse(
                "JLCPCB",
                number,
                others,
                Regex("C[1-9][0-9]*"),
                PartsListOptions(
                    listOf(
                        PartsColumn("Value", "Comment", isGrouping = true),
                        PartsColumn(PartsColumn.REFERENCE, "Designator"),
                        PartsColumn("Footprint", isGrouping = true, isWithoutLibrary = true),
                        PartsColumn(number, "JLCPCB Part #", isGrouping = true, otherNames = others),
                        PartsColumn(PartsColumn.QUANTITY, "Quantity"),
                    ),
                    withoutUnfitted = true,
                    tellingColumn = number,
                    mostOnLine = 200,
                ),
            )
        }

        /** PCBWay has no stock of its own to choose from. It buys what the list names by the numbers of the makers. */
        val PCBWAY: AssemblyHouse = AssemblyHouse(
            "PCBWay",
            "MPN",
            MAKER_NUMBERS,
            numberPattern = null,
            PartsListOptions(
                listOf(
                    PartsColumn(PartsColumn.ITEM_NUMBER, "Line#"),
                    PartsColumn(PartsColumn.REFERENCE, "Designator"),
                    PartsColumn(PartsColumn.QUANTITY, "Quantity"),
                    PartsColumn("Manufacturer", isGrouping = true, otherNames = MAKERS),
                    PartsColumn("MPN", isGrouping = true, otherNames = MAKER_NUMBERS),
                    PartsColumn("Value", isGrouping = true),
                    PartsColumn("Description"),
                    PartsColumn("Footprint", "Package", isGrouping = true, isWithoutLibrary = true),
                ),
                withoutUnfitted = true,
            ),
        )

        val ALL: List<AssemblyHouse> = listOf(JLCPCB, PCBWAY)
    }
}
