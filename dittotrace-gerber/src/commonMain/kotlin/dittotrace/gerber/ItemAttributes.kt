package dittotrace.gerber

/** What the things drawn with an aperture are for. */
data class ApertureFunction(
    val name: String,
    /** Whether the aperture is a slot in a drill file. */
    val isSlot: Boolean = false,
) {
    /** The attribute that says so. */
    val attribute: String get() = "TA.AperFunction,$name"

    companion object {
        val ETCHED_COMPONENT: ApertureFunction = ApertureFunction("EtchedComponent")
        val CONDUCTOR: ApertureFunction = ApertureFunction("Conductor")
        val PROFILE: ApertureFunction = ApertureFunction("Profile")
        val VIA_PAD: ApertureFunction = ApertureFunction("ViaPad")
        val NON_CONDUCTOR: ApertureFunction = ApertureFunction("NonConductor")
        val COMPONENT_PAD: ApertureFunction = ApertureFunction("ComponentPad")
        val SURFACE_PAD: ApertureFunction = ApertureFunction("SMDPad,CuDef")
        val BGA_PAD: ApertureFunction = ApertureFunction("BGAPad,CuDef")
        val CONNECTOR_PAD: ApertureFunction = ApertureFunction("ConnectorPad")
        val WASHER_PAD: ApertureFunction = ApertureFunction("WasherPad")
        val HEAT_SINK_PAD: ApertureFunction = ApertureFunction("HeatsinkPad")
        val TEST_PAD: ApertureFunction = ApertureFunction("TestPad")
        val GLOBAL_FIDUCIAL: ApertureFunction = ApertureFunction("FiducialPad,Global")
        val LOCAL_FIDUCIAL: ApertureFunction = ApertureFunction("FiducialPad,Local")
        val CASTELLATED_PAD: ApertureFunction = ApertureFunction("CastellatedPad")
        val CASTELLATED_DRILL: ApertureFunction = ApertureFunction("CastellatedDrill")
        val VIA_DRILL: ApertureFunction = ApertureFunction("ViaDrill")
        val BACK_DRILL: ApertureFunction = ApertureFunction("BackDrill")
        val COMPONENT_DRILL: ApertureFunction = ApertureFunction("ComponentDrill")
        val COMPONENT_SLOT: ApertureFunction = ApertureFunction("ComponentDrill", isSlot = true)
        val MECHANICAL_DRILL: ApertureFunction = ApertureFunction("MechanicalDrill")
        val MECHANICAL_SLOT: ApertureFunction = ApertureFunction("MechanicalDrill", isSlot = true)
        val PRESS_FIT_DRILL: ApertureFunction = ApertureFunction("ComponentDrill,PressFit")
        val PART_PLACE: ApertureFunction = ApertureFunction("ComponentMain")
        val PART_PIN: ApertureFunction = ApertureFunction("ComponentPin")
        val PART_OUTLINE: ApertureFunction = ApertureFunction("ComponentOutline,Footprint")
        val PART_COURTYARD: ApertureFunction = ApertureFunction("ComponentOutline,Courtyard")

        /** Any other use, in the maker's own words. */
        fun other(use: String): ApertureFunction = ApertureFunction("Other,$use")
    }
}

/** A pin of a part. Its [number] is empty for a pad that has none, and its [function] where nothing is known of it. */
data class PinName(val part: String, val number: String, val function: String = "")

/** What a file says about an object besides its shape. */
data class ItemAttributes(
    val function: ApertureFunction? = null,
    val pin: PinName? = null,
    /** The net of the object: empty for one that can have none, [NOT_CONNECTED] for one that has none, null to say nothing. */
    val net: String? = null,
    /** The part of the object, where no [pin] says it already. */
    val part: String? = null,
    /** More attributes of the object, by name. */
    val others: List<Pair<String, String>> = emptyList(),
) {
    /** The object attributes, in the order they are written. */
    internal val lines: List<Attribute> = buildList {
        pin?.let { add(Attribute("TO.P", it.fields)) }
        net?.let { add(Attribute("TO.N", gerberField(it))) }
        part?.let { add(Attribute("TO.C", gerberField(it))) }
        others.forEach { (name, value) -> add(Attribute("TO.$name", value)) }
    }

    private val PinName.fields: String get() {
        val named = gerberField(part) + "," + gerberField(number)
        return if (number.isEmpty() || function.isEmpty()) named else named + "," + gerberField(function)
    }

    companion object {
        val NONE: ItemAttributes = ItemAttributes()

        /** The net name of a pad that is joined to nothing. */
        const val NOT_CONNECTED: String = "N/C"
    }
}

internal data class Attribute(val name: String, val value: String) {
    val command: String get() = "$name,$value"
}
