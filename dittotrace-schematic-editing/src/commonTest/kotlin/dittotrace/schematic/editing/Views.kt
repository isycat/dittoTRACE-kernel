package dittotrace.schematic.editing

import dittotrace.expressions.Surroundings
import dittotrace.geometry.Point
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.schematic.view.SheetView
import dittotrace.testkit.kicadFile

internal object NoSurroundings : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.0
}

internal fun kicadSchematic(name: String): Schematic = checkNotNull(
    loadSchematicProject("qa/data/eeschema/$name.kicad_sch") { path -> runCatching { kicadFile(path) }.getOrNull() },
).schematic

/** The view of the first sheet of [schematic]. */
internal fun viewOf(schematic: Schematic): SheetView =
    SheetView(schematic.hierarchy.places.first().path, NoSurroundings).also { check(it.update(schematic)) }

internal fun SheetView.symbols(reference: String): List<Symbol> =
    file.items.items.filterIsInstance<Symbol>().filter { texts.symbols.reference(PlacedSymbol(place, it), withUnit = false) == reference }

/** A design of two parts with seven units each, `U1` and `U2`, on its one sheet. */
internal fun twoParts(): Schematic {
    val one = kicadSchematic("issue12814_1")
    val top = one.hierarchy.places.first()
    val fragment = one.copied(top, one.fileAt(top)?.items?.handles?.toSet().orEmpty())
    val pasted = PasteItems(checkNotNull(top.file), fragment, Point(2_540_000, 0), Uuid.NIL).applyTo(one)
    return (pasted as Outcome.Done).design
}
