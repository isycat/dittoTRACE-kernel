package dittotrace.project

import dittotrace.files.Json
import dittotrace.files.netClasses
import dittotrace.nets.NetClassFinder
import dittotrace.schematic.Label
import dittotrace.schematic.Schematic
import dittotrace.schematic.connectivity.Connectivity
import dittotrace.schematic.mapItems
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** Classes that labels give to nets, and what boards know of them. */
class LabelClassesTest {
    private fun flag(netClass: String) = """(netclass_flag "" (length 2.54) (shape round) (at 110 120 0)
        (effects (font (size 1.27 1.27))) (uuid "${id(30)}") (property "Netclass" "$netClass" (at 110 120 0)))"""

    /** The design whose label puts OUT into [netClass], with what KiCad [saved] of that. */
    private fun design(netClass: String?, saved: String = "{}"): Project {
        val drawn = SCHEMATIC.removeSuffix(")") + netClass?.let(::flag).orEmpty() + ")"
        val settings = SETTINGS.replace("\"net_settings\": {", "\"net_settings\": {\"netclass_assignments\": $saved,")
        val files = directory("amp.kicad_pro" to settings, "amp.kicad_sch" to drawn, "amp.kicad_pcb" to EMPTY_BOARD)
        return importKicadProject(files, "amp.kicad_pro").project
    }

    private fun Project.now() = withLabelClasses(Connectivity(StillWorld))

    private fun Project.classes(board: String = "amp") =
        netClasses(boardSettings(head.boards.single { it.name == board })["net_settings"] as Json.Object)

    private fun Project.classOf(net: String, board: String = "amp") = NetClassFinder(classes(board))[net].name.substringBefore(',')

    private fun Project.drawn(): Schematic = checkNotNull(loadSchematic())

    private fun Schematic.withLabels(change: (Label) -> Label) =
        withFiles(files.mapValues { (_, file) -> file.mapItems { if (it is Label) change(it) else it } })

    private fun Label.of(netClass: String) = copy(fields = fields.map { if (it.name == "Netclass") it.withText(netClass) else it })

    @Test
    fun aLabelPutsItsNetIntoAClassOnTheBoard() {
        val before = design("Power")
        assertEquals("Default", before.classOf("OUT"))
        val after = before.now()
        assertEquals("Power", after.classOf("OUT"))
        assertEquals("Default", after.classOf("MID"))
        assertEquals(1_000_000, NetClassFinder(after.classes())["OUT"].values.trackWidth)
        assertSame(after, after.now())
        assertEquals("Power", Project.read(after.toFile()).classOf("OUT"))
    }

    @Test
    fun whatKicadSavedGivesWayToWhatIsDrawn() {
        val stale = """{"OUT": ["Default"], "MID": ["Power"], "GONE": ["Power"]}"""
        assertEquals(mapOf("OUT" to setOf("Power")), design("Power", stale).now().classes().labels)
        assertEquals(emptyMap(), design(null, stale).now().classes().labels)
    }

    @Test
    fun aClassGoesWithItsLabelAndFollowsIt() {
        val connectivity = Connectivity(StillWorld)
        val start = design("Power").withLabelClasses(connectivity)
        fun Project.with(schematic: Schematic) = withSchematic(schematic).withLabelClasses(connectivity)
        val other = start.with(start.drawn().withLabels { it.of("Fast") })
        assertEquals(mapOf("OUT" to setOf("Fast")), other.classes().labels)
        val none = other.with(other.drawn().withLabels { it.of("") })
        assertEquals(emptyMap(), none.classes().labels)
        val back = none.with(start.drawn())
        assertEquals("Power", back.classOf("OUT"))
        val renamed = back.with(
            back.drawn().withLabels { if (it.text == "OUT") it.copy(content = it.content.copy(text = "SPEAKER")) else it },
        )
        assertEquals(mapOf("SPEAKER" to setOf("Power")), renamed.classes().labels)
    }

    @Test
    fun whatWasSaidByHandStays() {
        val before = design("Power")
        val after = before.now()
        assertEquals(before.classes().copy(labels = after.classes().labels), after.classes())
        assertEquals("Power", after.classOf("GND"))
        val without = after.withSchematic(after.drawn().withLabels { it.of("") }).now()
        assertEquals(before.classes(), without.classes())
        assertEquals(before.head, without.head)
    }

    @Test
    fun aLockedBoardKeepsItsClasses() {
        val project = design(null).withNewBoard("Made")
        val locked = project.withChanged(project.head.boards.single { it.name == "Made" }.copy(isLocked = true))
        val after = locked.withSchematic(design("Power").drawn()).now()
        assertEquals(listOf("Power", "Default"), listOf("amp", "Made").map { after.classOf("OUT", it) })
        val open = after.withChanged(after.head.boards.single { it.name == "Made" }.copy(isLocked = false))
        assertEquals("Power", open.classOf("OUT", "Made"))
    }
}
