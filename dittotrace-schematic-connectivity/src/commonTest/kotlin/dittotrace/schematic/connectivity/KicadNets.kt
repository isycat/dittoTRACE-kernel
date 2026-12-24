package dittotrace.schematic.connectivity

import dittotrace.expressions.Surroundings
import dittotrace.model.StackedPins
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.testkit.kicadFile

internal const val DATA = "qa/data/eeschema"

/** Loads one of the schematics that KiCad's own tests use. */
internal fun kicadSchematic(name: String): Schematic =
    checkNotNull(loadSchematicProject("$DATA/$name.kicad_sch") { path -> runCatching { kicadFile(path) }.getOrNull() }).schematic

internal object StoppedClock : Surroundings {
    override fun now(): Long = 1_700_000_000

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

internal fun netsOf(schematic: Schematic, variant: String = ""): Nets = Connectivity(StoppedClock).update(schematic, variant)

/** The pins of parts on each net, as `U1.3`, by the name of the net. */
internal fun Nets.pinsByNet(schematic: Schematic): Map<String, Set<String>> {
    val symbols = PlacedSymbols(schematic)
    val nets = HashMap<String, MutableSet<String>>()
    for (at in schematic.hierarchy.places) {
        val sheet = sheet(at.path) ?: continue
        sheet.wiring.items.forEachIndexed { i, item ->
            val pin = item.pin ?: return@forEachIndexed
            val part = PlacedSymbol(at, pin.symbol)
            val reference = symbols.reference(part, withUnit = false)
            if (reference.startsWith("#") || symbols.attributes(part).isExcludedFromBoard) return@forEachIndexed
            val pins = nets.getOrPut(this[sheet.netOf(sheet.wiring.islandOf(i))].name) { HashSet() }
            StackedPins.parse(pin.number).expanded().mapTo(pins) { "$reference.$it" }
        }
    }
    return nets
}
