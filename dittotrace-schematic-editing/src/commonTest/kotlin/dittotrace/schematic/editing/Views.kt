package dittotrace.schematic.editing

import dittotrace.expressions.Surroundings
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
