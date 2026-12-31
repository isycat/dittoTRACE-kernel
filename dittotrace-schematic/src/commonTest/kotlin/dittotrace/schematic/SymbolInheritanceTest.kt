package dittotrace.schematic

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SymbolInheritanceTest {
    private fun field(name: String, text: String, isVisible: Boolean = true): Field {
        val kind = FieldKind.entries.find { it.fixedName == name } ?: FieldKind.USER
        return Field(kind, name, StyledText(text, TextFormat(Point(12700, 12700))), isVisible = isVisible)
    }

    private fun symbol(name: String, vararg fields: Field, parent: String? = null) =
        LibrarySymbol(LibraryId("", name), fields.asList(), parent = parent)

    private fun LibrarySymbol.text(name: String) = fields.named(name)?.text

    private fun LibrarySymbol.madeFrom(vararg others: LibrarySymbol) = whole { name -> others.find { it.name == name } }

    private val map = PinMap("ROOT-MAP", mapOf("1" to "8"))
    private val small = AssociatedFootprint(LibraryId("Package_SO", "SOIC-8"), "ROOT-MAP")

    @Test
    fun wholeSymbolHasWhatItsParentsHave() {
        val root = symbol("root", field("Value", "10k"), field("Maker", "ACME"), field("Datasheet", "old")).copy(keywords = "part")
        val middle = symbol("middle", field("Value", ""), field("Datasheet", "new"), parent = "root")
        val leaf = symbol("leaf", field("Maker", ""), field("Own", "x"), parent = "middle").copy(footprintFilters = listOf("SOIC*"))
        val whole = checkNotNull(leaf.madeFrom(root, middle))
        assertNull(whole.parent)
        assertEquals("leaf", whole.name)
        assertEquals(listOf("10k", "", "new", "x"), listOf("Value", "Maker", "Datasheet", "Own").map { whole.text(it) })
        assertEquals("part", whole.keywords)
        assertEquals(listOf("SOIC*"), whole.footprintFilters)
        assertEquals(root, root.madeFrom())
        assertNull(leaf.madeFrom(root))
        assertNull(leaf.madeFrom(middle.copy(parent = "leaf")))
    }

    /** The footprints and the maps that these name come from one symbol. */
    @Test
    fun pinMapsComeFromTheNearestSymbolThatHasThem() {
        val root = symbol("root").copy(pinMaps = listOf(map), footprints = listOf(small))
        val middle = symbol("middle", parent = "root")
        val leaf = symbol("leaf", parent = "middle")
        val whole = checkNotNull(leaf.madeFrom(root, middle))
        assertEquals(listOf(map), whole.pinMaps)
        assertEquals(listOf(small), whole.footprints)
        val own = AssociatedFootprint(LibraryId("Package_SO", "VSSOP-8"), "LEAF-MAP")
        val other = checkNotNull(leaf.copy(footprints = listOf(own)).madeFrom(root, middle))
        assertEquals(listOf(own), other.footprints)
        assertTrue(other.pinMaps.isEmpty())
    }

    private val parent = symbol("parent", field("Value", "10k"), field("Maker", "ACME"), field("MPN", "12345"))
    private val child = symbol("child", field("Value", ""), parent = "parent")

    @Test
    fun chosenFieldsAreUpdatedAndAdded() {
        assertEquals("12345", child.withFieldsOf(parent, FieldUpdate()).text("MPN"))
        val one = child.withFieldsOf(parent, FieldUpdate(setOf("Maker")))
        assertEquals(listOf("", "ACME", null), listOf("Value", "Maker", "MPN").map { one.text(it) })
        val fixed = child.withFieldsOf(parent, FieldUpdate(setOf("Value")))
        assertEquals(listOf("10k", null), listOf("Value", "Maker").map { fixed.text(it) })
        assertEquals(child, child.withFieldsOf(parent, FieldUpdate(emptySet())))
    }

    @Test
    fun fieldsThatTheParentLacksStayUnlessAskedFor() {
        val more = child.copy(fields = child.fields + field("ChildOnly", "keep-me"))
        assertEquals("keep-me", more.withFieldsOf(parent, FieldUpdate()).text("ChildOnly"))
        assertNull(more.withFieldsOf(parent, FieldUpdate(removesOthers = true)).text("ChildOnly"))
    }

    @Test
    fun onlyWhatIsAskedForChanges() {
        val own = symbol("child", field("Maker", "own", isVisible = false), parent = "parent")
        val none = FieldUpdate(text = false, visibility = false, look = false, places = false)
        fun updated(update: FieldUpdate) = checkNotNull(own.withFieldsOf(parent, update).fields.named("Maker"))
        assertEquals("own" to false, updated(none).let { it.text to it.isVisible })
        assertEquals("own" to true, updated(none.copy(visibility = true)).let { it.text to it.isVisible })
        assertEquals("ACME" to false, updated(none.copy(text = true)).let { it.text to it.isVisible })
        val bare = symbol("parent", field("Maker", ""))
        assertEquals("own", own.withFieldsOf(bare, FieldUpdate()).text("Maker"))
        assertEquals("", own.withFieldsOf(bare, FieldUpdate(emptyText = true)).text("Maker"))
    }
}
