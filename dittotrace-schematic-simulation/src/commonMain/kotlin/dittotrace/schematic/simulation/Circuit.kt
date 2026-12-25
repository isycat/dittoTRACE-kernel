package dittotrace.schematic.simulation

import dittotrace.netlist.NetlistSource
import dittotrace.netlist.NetlistUse
import dittotrace.netlist.partsById
import dittotrace.schematic.Label
import dittotrace.schematic.LabelShape
import dittotrace.schematic.Note
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.TextBox
import dittotrace.schematic.TextOwner
import dittotrace.simulation.LibraryFiles
import dittotrace.simulation.ModelField
import dittotrace.simulation.ModelLibraries
import dittotrace.simulation.ModelType
import dittotrace.simulation.RepeatedModel
import dittotrace.simulation.SpiceItem

/** A net that a subcircuit made of a schematic shows to the outside, and the way signals go through it. */
data class Port(val name: String, val direction: LabelShape)

/**
 * What a schematic is to a circuit simulator: its parts, the libraries they need, and the instructions on its sheets.
 * [problems] says what could not be read; a part that makes no sense is not among the [items].
 */
class Circuit internal constructor(
    val items: List<SpiceItem>,
    val includes: List<String>,
    val directives: List<String>,
    val ports: List<Port>,
    val problems: List<String>,
) {
    /** The nets that parts are on, by their names in SPICE. */
    val nets: Set<String> by lazy { items.flatMapTo(LinkedHashSet()) { it.pinNets } }

    fun item(reference: String): SpiceItem? = items.find { it.reference == reference }
}

/**
 * The circuit that the schematic describes, with the models of [files]. With a [top], it is only what is on that sheet and
 * those below it. With [hasPorts], the nets of hierarchical labels are its ports and have the names of those.
 */
fun NetlistSource.circuit(files: LibraryFiles, top: SheetPlace? = null, hasPorts: Boolean = false): Circuit =
    CircuitBuilder(this, files, top).build(hasPorts)

private class CircuitBuilder(private val source: NetlistSource, files: LibraryFiles, private val top: SheetPlace?) {
    private val schematic = source.symbols.schematic
    private val places = schematic.hierarchy.places.filter {
        !source.areas.attributes(it).isExcludedFromSimulation && (top == null || it.isWithin(top))
    }
    private val libraries = ModelLibraries(EmbeddedLibraries(schematic.embedded, files))
    private val models = SymbolModels(source.texts, libraries)
    private val units = PartUnits(source, models)
    private val problems = mutableListOf<String>()
    private val rawIncludes = HashSet<String>()
    private val modelNames = FreshNames()
    private var openPins = 0

    fun build(hasPorts: Boolean): Circuit {
        val directives = places.flatMap(::directives)
        val ports = if (hasPorts) ports() else emptyMap()
        val names = ports.mapValues { it.value.name }
        val items = source.partsById(NetlistUse.SIMULATION, top).mapNotNull { item(it, names) }
        val includes = libraries.libraries.map { it.path } + rawIncludes.sorted()
        return Circuit(
            items,
            includes.map(::expanded),
            directives,
            ports.entries.sortedBy { it.key }.map { it.value },
            problems.distinct(),
        )
    }

    private fun expanded(path: String) = source.texts.ofProject(path).replace('\\', '/')

    private fun directives(place: SheetPlace): List<String> = schematic.fileAt(place)?.items?.items.orEmpty().mapNotNull { item ->
        val text = when (item) {
            is Note -> item.content.text.takeIf { !item.isExcludedFromSimulation }
            is TextBox -> item.box.content.text.takeIf { !item.isExcludedFromSimulation }
            else -> null
        }
        text?.let { source.texts.shown(it, TextOwner.OfSheet(place)) }?.takeIf(::isForSpice)
    }

    private fun ports(): Map<String, Port> {
        val ports = HashMap<String, Port>()
        for (place in places) {
            for (label in schematic.fileAt(place)?.items?.items.orEmpty()) {
                if (label !is Label || label.kind != Label.Kind.HIERARCHICAL) continue
                val net = source.nets.netOf(place.path, label.id)?.takeIf { !it.isBus } ?: continue
                ports.getOrPut(net.name) { Port(spiceName(source.texts.shown(label.text, TextOwner.OfLabel(place, label))), label.shape) }
            }
        }
        return ports
    }

    private fun item(it: PlacedSymbol, ports: Map<String, String>): SpiceItem? {
        val plain = modelled(it) ?: return null
        val pads = source.pads(it, NetlistUse.DESIGN)
        val nets = pads.map { pad -> (ports[pad.net] ?: spiceName(pad.net)).ifEmpty { "NC-${++openPins}" } }
        val pattern = models.text(it, ModelField.NODES)
        val written = if (pattern.isEmpty()) nets else written(plain.reference, pattern, nets) ?: return null
        return SpiceItem(plain.reference, plain.model, plain.baseName, plain.modelName, pads.map { pad -> pad.number }, written)
    }

    private fun written(reference: String, pattern: String, nets: List<String>): List<String>? {
        val read = NodePattern.parse(pattern)
        if (read == null) problems += "Error in parsing model '$reference': Sim.NodesFormat '$pattern' cannot be read"
        val filled = read?.fill(nets)
        if (read != null && filled == null) {
            problems += "Error in parsing model '$reference': Sim.NodesFormat does not have one '?' for each of ${nets.size} pins"
        }
        return filled
    }

    /** The part with its model, still without nets; null where it cannot be simulated. */
    private fun modelled(it: PlacedSymbol): SpiceItem? {
        val reference = source.reference(it)
        val decomposition = units.decomposition(it)
        val isRepeated = decomposition.isRepeated && units.hasUnits(it)
        val named = models.model(it, problems, if (isRepeated) "" else units.joinedPins(it))
        if (!isRepeated) {
            named.model.rawLibrary.let { library -> if (library.isNotEmpty()) rawIncludes += library }
            val item = SpiceItem(reference, named.model, named.name)
            return item.with(modelName = if (item.needsModelLine) modelNames.fresh(item.ownModelName) else item.ownModelName)
        }
        val isSubcircuit = named.model.type == ModelType.SUBCKT && named.name.isNotEmpty()
        if (!isSubcircuit) {
            problems += "Symbol '$reference' uses repeat-per-unit decomposition, which requires a named subcircuit model."
        }
        val pins = (if (isSubcircuit) units.unitPins(it, problems) else null) ?: return null
        return RepeatedModel.of(named.model, named.name, pins, decomposition.sharedPins, problems)
            ?.let { model -> SpiceItem(reference, model, model.name, model.name) }
    }
}
