package dittotrace.netlist.files

import dittotrace.expressions.Surroundings
import dittotrace.netlist.Netlist
import dittotrace.netlist.NetlistPart
import dittotrace.netlist.NetlistSource
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.connectivity.Connectivity
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.testkit.kicadFile

internal const val DATA = "qa/data/eeschema"
internal val ORIGIN = NetlistOrigin("test.kicad_sch", "2026-12-24T12:00:00", "test")

private object StoppedClock : Surroundings {
    override fun now(): Long = 1_700_000_000

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

/** One of the schematics that KiCad's tests use. */
internal fun kicadSchematic(name: String): Schematic =
    checkNotNull(loadSchematicProject("$DATA/$name.kicad_sch") { path -> runCatching { kicadFile(path) }.getOrNull() }).schematic

internal fun Schematic.source(variant: String = ""): NetlistSource =
    NetlistSource(this, Connectivity(StoppedClock).update(this, variant), StoppedClock, variant)

internal fun Netlist.part(reference: String): NetlistPart = parts.single { it.reference == reference }

/** This with what [change] makes of each item. */
internal fun Schematic.edited(change: (SchematicItem) -> SchematicItem): Schematic = withFiles(
    files.mapValues { (_, file) ->
        file.copy(items = file.items.edited { file.items.forEach { handle, item -> set(handle, change(item)) } })
    },
)
