package dittotrace.schematic.view

import dittotrace.expressions.Surroundings
import dittotrace.schematic.Schematic
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.testkit.kicadFile

private const val DATA = "qa/data/eeschema"

internal object NoSurroundings : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.0
}

internal fun kicadSchematic(name: String): Schematic =
    checkNotNull(loadSchematicProject("$DATA/$name.kicad_sch") { path -> runCatching { kicadFile(path) }.getOrNull() }).schematic

/** The view of a sheet of [schematic]: of the first at its top, or of that numbered [sheet] in its hierarchy. */
internal fun viewOf(schematic: Schematic, sheet: Int = 0): SheetView =
    SheetView(schematic.hierarchy.places[sheet].path, NoSurroundings).also { check(it.update(schematic)) }
