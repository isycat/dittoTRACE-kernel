package dittotrace.schematic.checks

import dittotrace.expressions.TextUse
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.RuleAreas
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.SheetFile
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextOwner
import dittotrace.schematic.connectivity.Claim
import dittotrace.schematic.connectivity.Connectable
import dittotrace.schematic.connectivity.Net
import dittotrace.schematic.connectivity.NetChains
import dittotrace.schematic.connectivity.Nets
import dittotrace.schematic.connectivity.SheetNets
import dittotrace.schematic.simulation.SymbolModels
import dittotrace.simulation.ModelLibraries

/** What is connected, with the [totals] of nets that were worked out so far. */
internal class Wiring(val nets: Nets, val chains: NetChains, private val totals: MutableMap<Int, NetTotals>) {
    fun totalsOf(net: Net): NetTotals = totals[net.id]?.takeIf { it.net === net } ?: NetTotals(net).also { totals[net.id] = it }
}

/** The schematic as it is checked. */
internal class Design(
    private val wiring: Wiring,
    val settings: CheckSettings,
    val symbols: PlacedSymbols,
    val texts: SchematicTexts,
    val libraries: Libraries?,
    models: ModelLibraries?,
) {
    val nets: Nets get() = wiring.nets
    val chains: NetChains get() = wiring.chains
    val schematic: Schematic get() = symbols.schematic
    val models: SymbolModels? = models?.let { SymbolModels(texts, it) }
    val areas: RuleAreas by lazy(LazyThreadSafetyMode.NONE) { RuleAreas(texts) }

    fun totalsOf(net: Net): NetTotals = wiring.totalsOf(net)

    fun reference(it: PlacedSymbol, withUnit: Boolean = false): String = symbols.reference(it, withUnit)

    fun fieldText(it: PlacedSymbol, field: Field, use: TextUse = TextUse.SHOWN): String = texts.shown(TextOwner.OfSymbol(it), field, use)

    fun footprintOf(it: PlacedSymbol): String = it.symbol.field(FieldKind.FOOTPRINT)?.let { field -> fieldText(it, field) }.orEmpty()
}

/** Which items of a fault the check names the sheets of. */
internal enum class Placed { NONE, FIRST, ALL }

/** Takes in what is found, for the checks that are on. */
internal class Findings(private val settings: CheckSettings) {
    val violations = mutableListOf<Violation>()

    fun isOn(check: Check): Boolean = settings.isOn(check)

    fun add(violation: Violation) {
        if (isOn(violation.check)) violations += violation
    }
}

/** One sheet where it is shown, with its nets. */
internal class SheetScope(val design: Design, val place: SheetPlace, val file: SheetFile, val nets: SheetNets) {
    val wiring = nets.wiring
    val findings = Findings(design.settings)
    val symbols: List<PlacedSymbol> by lazy(LazyThreadSafetyMode.NONE) {
        file.items.items.filterIsInstance<Symbol>().map { PlacedSymbol(place, it) }
    }

    private val claims: Map<Uuid, Claim> by lazy(LazyThreadSafetyMode.NONE) {
        val map = HashMap<Uuid, Claim>()
        for (subnet in nets.subnets) for (claim in subnet.claims) map[claim.item.id] = claim
        map
    }

    fun claimOf(item: Connectable): Claim? = claims[item.id]

    /** What an item wants its net to be called. */
    fun nameOf(item: Connectable): String = claims[item.id]?.name.orEmpty()

    fun netOf(item: Int): Net = design.nets[nets.netOf(wiring.islandOf(item))]

    fun netOfSubnet(subnet: Int): Net = design.nets[nets.netOf(subnet)]

    /** The same file where other sheets show it, if those come before this one. */
    private val earlier: List<SheetNets> by lazy(LazyThreadSafetyMode.NONE) {
        val showing = place.file?.let(design.schematic.hierarchy::showing).orEmpty()
        showing.takeWhile { it !== place }.mapNotNull { design.nets.sheet(it.path) }
    }

    /** Whether nothing was said of a subnet yet where its file is shown before, with the same item to name it. */
    fun isFirstOfItsKind(subnet: Int): Boolean {
        val driver = nets.subnets[subnet].claims.firstOrNull()?.item?.id ?: return true
        return earlier.none { other ->
            val at = other.subnetOf(driver)
            at >= 0 && other.subnets[at].claims.firstOrNull()?.item?.id == driver
        }
    }

    val isFirstOfFile: Boolean get() = earlier.isEmpty()

    fun report(check: Check, at: Point, items: List<Uuid>, placed: Placed = Placed.NONE, text: String = check.title) {
        val sheets: List<UuidPath> = when (placed) {
            Placed.NONE -> emptyList()
            Placed.FIRST -> listOf(place.path)
            Placed.ALL -> List(minOf(2, items.size)) { place.path }
        }
        findings.add(Violation(check, place.path, at, items, text, sheets))
    }

    fun report(check: Check, item: Connectable, placed: Placed = Placed.FIRST, text: String = check.title) =
        report(check, item.at, listOf(item.id), placed, text)
}

/** What a net has on all its sheets that decides whether something on one of them is wired to anything. */
internal class NetTotals(val net: Net) {
    /** What hangs together on one sheet besides its wires. */
    class OnSheet {
        var pins = 0
        var sheetPins = 0
        val hierarchicalLabels = HashSet<String>()
        val busNames = HashSet<String>()

        val waysUpAndDown: Int get() = sheetPins + hierarchicalLabels.size
    }

    private val sheets = HashMap<UuidPath, OnSheet>()

    /** The pins of parts, where pins that are one count once. */
    val partPins: Int = net.subnets.sumOf { it.countedPins }
    var pins: Int = 0
        private set
    var hasLabel: Boolean = false
        private set
    val hasNoConnect: Boolean = net.subnets.any { it.hasNoConnect }

    /** Whether there is more on it than power symbols and wires. */
    var isSignal: Boolean = net.ways.isNotEmpty()
        private set

    init {
        for (subnet in net.subnets) {
            val sheet = sheets.getOrPut(subnet.place.path) { OnSheet() }
            val names = subnet.claims.associate { it.item.id to it.name }
            for (item in subnet.members) {
                when (item.kind) {
                    Connectable.Kind.PIN -> {
                        pins++
                        sheet.pins++
                        if (item.pin?.isOfPowerSymbol == false) isSignal = true
                    }
                    Connectable.Kind.SHEET_PIN -> {
                        sheet.sheetPins++
                        isSignal = true
                    }
                    Connectable.Kind.LOCAL_LABEL, Connectable.Kind.GLOBAL_LABEL, Connectable.Kind.HIERARCHICAL_LABEL -> {
                        hasLabel = true
                        isSignal = true
                        if (item.kind == Connectable.Kind.HIERARCHICAL_LABEL) sheet.hierarchicalLabels += names[item.id].orEmpty()
                    }
                    else -> Unit
                }
            }
        }
        for (way in net.ways) for ((place, name) in way.names) sheets.getOrPut(place.path) { OnSheet() }.busNames += name
    }

    private val connections: Int = partPins + sheets.entries.sumOf { (path, sheet) ->
        sheet.sheetPins + sheet.busNames.size + if (path.steps.size > 1) sheet.hierarchicalLabels.size else 0
    }

    fun on(sheet: UuidPath): OnSheet? = sheets[sheet]

    /** What a label on [sheet] connects to: buses on that sheet do not count. */
    fun connectionsFrom(sheet: UuidPath): Int = connections - (sheets[sheet]?.busNames?.size ?: 0)
}
