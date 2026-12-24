package dittotrace.schematic.simulation

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.expressions.Surroundings
import dittotrace.geometry.Point
import dittotrace.model.normalizedPath
import dittotrace.netlist.NetlistSource
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.connectivity.Connectivity
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.simulation.LibraryFile
import dittotrace.simulation.LibraryFiles
import dittotrace.testkit.kicadFile

private const val DATA = "qa/data/eeschema"

private object StoppedClock : Surroundings {
    override fun now(): Long = 1_700_000_000

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

/** One of the schematics that KiCad's tests use, with the libraries beside it. */
internal class Simulated(val schematic: Schematic, val files: LibraryFiles) {
    fun source(variant: String = ""): NetlistSource =
        NetlistSource(schematic, Connectivity(StoppedClock).update(schematic, variant), StoppedClock, variant)

    fun circuit(): Circuit = source().circuit(files)

    /** This with what [change] makes of each item. */
    fun edited(change: (SchematicItem) -> SchematicItem) = Simulated(
        schematic.withFiles(
            schematic.files.mapValues { (_, file) ->
                file.copy(items = file.items.edited { file.items.forEach { handle, item -> set(handle, change(item)) } })
            },
        ),
        files,
    )
}

internal fun simulated(name: String): Simulated {
    val path = "$DATA/$name.kicad_sch"
    val folder = path.substringBeforeLast('/')
    fun read(at: String) = runCatching { kicadFile(at) }.getOrNull()
    val files = LibraryFiles { library, from ->
        val at = normalizedPath("${from?.substringBeforeLast('/') ?: folder}/${library.substringAfter("\${KIPRJMOD}/")}")
        read(at)?.let { LibraryFile(at, it.decodeToString()) }
    }
    return Simulated(checkNotNull(loadSchematicProject(path, ::read)).schematic.withCurrentModelFields(files), files)
}

internal fun field(name: String, text: String): Field = Field(FieldKind.USER, name, StyledText(text, TextFormat(Point(12700, 12700))))
