package dittotrace.schematic.editing

import dittotrace.model.Command
import dittotrace.model.CommandSeries
import dittotrace.model.LibraryId
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Attributes
import dittotrace.schematic.FieldKind
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.files.SchematicFile
import dittotrace.schematic.files.writeSchematicFile
import dittotrace.schematic.ownAttributes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class VariantEditingTest {
    private val design by lazy { kicadSchematic("variant_test/variant_test") }
    private val top by lazy { design.hierarchy.places.first() }
    private val path by lazy { checkNotNull(top.file) }
    private val handle by lazy { file(design).items.handles.first { file(design).items[it] is Symbol } }

    private fun file(schematic: Schematic): SheetFile = schematic.files.getValue(path)

    private fun Schematic.after(vararg commands: Command<Schematic>): Schematic =
        assertIs<Outcome.Done<Schematic>>(CommandSeries("Test", commands.asList()).applyTo(this)).design

    private fun Schematic.symbol() = file(this).items[handle] as Symbol

    private fun Schematic.changed(variant: String, attributes: Attributes = Attributes.NONE, value: String? = null): Schematic {
        val fields = if (value == null) emptyMap() else mapOf("Value" to value)
        val content = symbol().variant(top.path, variant).copy(attributes = attributes, fields = fields)
        return after(ChangeVariant(path, handle, top.path, variant, content, Uuid.NIL))
    }

    private fun Schematic.value(variant: String) = PlacedSymbols(this, variant).let { symbols ->
        symbols.text(PlacedSymbol(top, symbol()), checkNotNull(symbol().field(FieldKind.VALUE)))
    }

    private fun Schematic.attributes(variant: String) = PlacedSymbols(this, variant).ownAttributes(PlacedSymbol(top, symbol()))

    private val notFitted = Attributes(isNotFitted = true, isExcludedFromParts = true)

    @Test
    fun variantDiffersOnlyWhereItSaysSo() {
        val changed = design.after(AddVariant("A", "first"), AddVariant("B")).changed("A", notFitted, "10K")
        assertEquals(listOf("10K", "1K", "1K"), listOf("A", "B", "").map { changed.value(it) })
        assertEquals(listOf(notFitted, Attributes.NONE, Attributes.NONE), listOf("A", "B", "").map { changed.attributes(it) })
        assertEquals("first", changed.settings.variants["A"])
        assertEquals("other", changed.after(DescribeVariant("A", "other")).settings.variants["A"])
    }

    @Test
    fun variantLikeTheDesignIsNotKept() {
        val added = design.after(AddVariant("Ghost"))
        assertEquals(added.symbol(), added.changed("Ghost", value = "1K").symbol())
        val back = added.changed("Ghost", notFitted, "10K").changed("Ghost")
        assertEquals(added.symbol(), back.symbol())
        assertFalse("Ghost" in writeSchematicFile(SchematicFile(file(back))).decodeToString())
        assertTrue("Ghost" in writeSchematicFile(SchematicFile(file(added.changed("Ghost", notFitted)))).decodeToString())
    }

    @Test
    fun variantsAreRenamedCopiedAndRemovedWithWhatTheySay() {
        val changed = design.after(AddVariant("Old", "text")).changed("Old", notFitted, "100K")
        val renamed = changed.after(RenameVariant("Old", "New"))
        assertFalse("Old" in renamed.settings.variants)
        assertEquals("text", renamed.settings.variants["New"])
        assertEquals("100K" to notFitted, renamed.value("New") to renamed.attributes("New"))
        val copied = changed.after(AddVariant("Copy", like = "Old"))
        assertEquals("text", copied.settings.variants["Copy"])
        assertEquals("100K" to notFitted, copied.value("Copy") to copied.attributes("Copy"))
        val apart = copied.changed("Copy", value = "47K")
        assertEquals(listOf("100K", "47K"), listOf("Old", "Copy").map { apart.value(it) })
        val removed = copied.after(RemoveVariant("Old"))
        assertEquals(listOf("1K", "100K"), listOf("Old", "Copy").map { removed.value(it) })
        assertFalse("Old" in removed.symbol().instances.flatMap { it.variants.keys })
    }

    @Test
    fun namesOfVariantsAreCheckedFirst() {
        val added = design.after(AddVariant("A"), AddVariant("B"))
        val wrong = listOf(
            AddVariant("A"),
            AddVariant(""),
            AddVariant("C", like = "D"),
            RenameVariant("A", "B"),
            RenameVariant("C", "D"),
            RemoveVariant("C"),
            DescribeVariant("C", ""),
        )
        for (command in wrong) assertIs<Outcome.Refused>(command.applyTo(added), "$command")
    }

    /** The other symbol needs its pins where the drawn one has them. */
    @Test
    fun anotherSymbolCanTakeThePlaceOfTheDrawnOne() {
        val added = design.after(AddVariant("A"))
        val drawn = checkNotNull(file(added).librarySymbol(added.symbol()))
        val id = LibraryId("Other", "Part")
        val content = added.symbol().variant(top.path, "A").copy(symbol = id)
        val command = ChangeVariant(path, handle, top.path, "A", content, Uuid.NIL)
        assertIs<Outcome.Refused>(command.applyTo(added))
        assertIs<Outcome.Refused>(command.copy(library = drawn.copy(items = emptyList())).applyTo(added))
        val changed = added.after(command.copy(library = drawn))
        val symbols = PlacedSymbols(changed, "A")
        assertEquals(id, symbols.substitute(PlacedSymbol(top, changed.symbol()))?.id)
        assertFalse("$id" in file(changed.after(RemoveVariant("A"), DeleteItems(path, setOf(handle), Uuid.NIL))).symbols)
    }
}
