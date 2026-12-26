package dittotrace.schematic.editing

import dittotrace.model.Outcome
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import dittotrace.schematic.find
import dittotrace.schematic.named
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

class ManySymbolsTest {
    private val path = "qa/data/eeschema/issue12814_1.kicad_sch"
    private val design by lazy { twoParts() }
    private val spots by lazy {
        design.files.getValue(path).items.let { items -> items.handles.filter { items[it] is Symbol }.map { SymbolSpot(path, it) }.toSet() }
    }

    private fun EditSymbols.on(schematic: Schematic) = assertIs<Outcome.Done<Schematic>>(applyTo(schematic)).design

    private fun Schematic.symbols() = spots.map { files.getValue(path).items[it.handle] as Symbol }

    @Test
    fun allSymbolsGetTheSameTextsAndMarks() {
        val texts = mapOf("Value" to "BBB", "Maker" to "ACME")
        val edited = EditSymbols(spots, texts, mapOf(SymbolAttribute.NOT_FITTED to true)).on(design)
        for ((old, new) in design.symbols() zip edited.symbols()) {
            assertEquals("BBB", new.fields.find(FieldKind.VALUE)?.text)
            assertFalse(checkNotNull(new.fields.named("Maker")).isVisible)
            assertEquals(old.fields.find(FieldKind.REFERENCE), new.fields.find(FieldKind.REFERENCE))
        }
        val shared = edited.sharedByMany(spots)
        assertEquals(texts, shared.texts.filterKeys { it in texts })
        assertEquals(true, shared.attributes[SymbolAttribute.NOT_FITTED])
        assertSame(edited, EditSymbols(spots, texts).on(edited))
        val without = EditSymbols(spots, mapOf("Maker" to null)).on(edited)
        assertNull(without.symbols().first().fields.named("Maker"))
    }

    @Test
    fun whatDiffersIsNotShared() {
        val edited = EditSymbols(setOf(spots.first()), mapOf("Maker" to "A"), mapOf(SymbolAttribute.NOT_IN_PARTS to true)).on(design)
        val shared = edited.sharedByMany(spots)
        assertEquals(mapOf("Maker" to null), shared.texts.filterKeys { it == "Maker" })
        assertNull(shared.attributes[SymbolAttribute.NOT_IN_PARTS])
    }

    @Test
    fun referencesAreNotShared() {
        assertIs<Outcome.Refused>(EditSymbols(spots, mapOf("Reference" to "R1")).applyTo(design))
        assertIs<Outcome.Refused>(EditSymbols(setOf(SymbolSpot(path, -1))).applyTo(design))
    }
}
