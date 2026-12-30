package dittotrace.schematic.connectivity

import dittotrace.model.EscapeFor
import dittotrace.model.Uuid
import dittotrace.model.escaped
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.LabelShape
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PowerScope
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextOwner
import dittotrace.schematic.ownAttributes

/** What joins parts of nets that do not touch: they have the same key. */
internal data class NetKey(val scope: Scope, val place: NetPlace?, val name: String, val isBus: Boolean = false) : Comparable<NetKey> {
    enum class Scope { SHEET, DESIGN, SHEET_PIN }

    override fun compareTo(other: NetKey): Int {
        var order = scope.compareTo(other.scope)
        if (order == 0 && place != null && other.place != null) order = place.compareTo(other.place)
        if (order == 0) order = compareNames(name, other.name)
        return if (order == 0) isBus.compareTo(other.isBus) else order
    }
}

/** The part of a net or a bus that is connected on one sheet, where that is shown. */
class Subnet internal constructor(
    val place: NetPlace,

    /** What it is made of, by id. */
    val members: List<Connectable>,

    /** The names its members want: the one chosen, and then the others from the best on. */
    val claims: List<Claim>,
    val netClasses: List<String>,

    /** Whether it is of a bus, and not of a net. */
    val isBus: Boolean,

    /** The pins that count as one each, without those of power symbols. */
    val countedPins: Int,
) : Comparable<Subnet> {
    val id: PlacedId = PlacedId(place, members[0].id)
    internal val keys: List<NetKey> = keysOfClaims()

    private fun keysOfClaims(): List<NetKey> {
        val keys = LinkedHashSet<NetKey>()
        for (claim in claims) {
            if (claim.source.isGlobal) keys += NetKey(NetKey.Scope.DESIGN, null, claim.name)
            if (claim.source.isStrong) keys += NetKey(NetKey.Scope.SHEET, place, claim.name)
            val port = if (claim.source == NameSource.HIERARCHICAL_LABEL) place else claim.inside
            if (port != null) keys += NetKey(NetKey.Scope.SHEET_PIN, port, claim.name, isBus)
        }
        return keys.toList()
    }

    internal val ids: List<PlacedId> get() = members.map { PlacedId(place, it.id) }

    val hasNoConnect: Boolean get() = members.any { it.kind == Connectable.Kind.NO_CONNECT }

    override fun compareTo(other: Subnet): Int = place.compareTo(other.place).let { if (it != 0) it else id.id.compareTo(other.id.id) }

    /** Whether nothing about this is other than in [other], where only the items may have been read again. */
    internal fun isSame(other: Subnet): Boolean = place === other.place && isBus == other.isBus && countedPins == other.countedPins &&
        members.size == other.members.size && members.indices.all { members[it].isSame(other.members[it]) } &&
        claims == other.claims && netClasses == other.netClasses && keys == other.keys

    override fun toString(): String = claims.firstOrNull()?.fullName ?: id.toString()
}

internal fun Connectable.isSame(other: Connectable): Boolean =
    id == other.id && kind == other.kind && (item === other.item || item == other.item) && pin?.library == other.pin?.library

/** Works out the subnets of one sheet where it is shown. */
internal class SubnetBuilder(
    private val at: SheetPlace,
    private val place: NetPlace,
    private val wiring: SheetWiring,
    private val texts: SchematicTexts,
    private val buses: BusSchemas,
    private val insideOf: (Sheet) -> NetPlace?,
) {
    private val path = texts.pathName(at, forNet = true)
    private val owners = HashMap<Uuid, PinOwner>()
    private val inside = HashMap<Uuid, SheetPlace?>()

    fun build(): List<Subnet> {
        val claims = wiring.items.map(::claimOf)
        val classes = wiring.items.map { (it.item as? Label)?.let(::classesOf).orEmpty() }.toTypedArray()
        for (area in wiring.areas) {
            val names = area.directives.flatMap { classes[it] }
            if (names.isNotEmpty()) for (i in area.members) classes[i] += names
        }
        return wiring.islands.map { subnet(it, claims, classes) }
    }

    private fun subnet(island: Island, claimOf: List<Claim?>, classesOf: Array<List<String>>): Subnet {
        val members = island.members
        val claims = members.map { claimOf[it] }.filterNotNull().sortedWith(Claim.BEST_FIRST).toMutableList()
        Claim.strongest(claims) { it }.let { if (it > 0) claims.add(0, claims.removeAt(it)) }
        val isBus = if (claims.isEmpty()) island.hasBusLine else claims[0].bus != null
        val classes = if (claims.isEmpty()) emptyList() else members.flatMap { classesOf[it] }.distinct().sortedWith(::compareNames)
        val pins = members.filter { wiring.items[it].pin?.isOfPowerSymbol == false }.distinctBy { wiring.groups[it] }.size
        return Subnet(place, members.map { wiring.items[it] }, claims, classes, isBus, pins)
    }

    private fun claimOf(item: Connectable): Claim? = when (item.kind) {
        Connectable.Kind.PIN -> item.pin?.let { pinClaim(it, PlacedId(place, item.id)) }
        Connectable.Kind.SHEET_PIN -> sheetPinClaim(item)
        Connectable.Kind.LOCAL_LABEL -> labelClaim(item, NameSource.LOCAL_LABEL)
        Connectable.Kind.GLOBAL_LABEL -> labelClaim(item, NameSource.GLOBAL_LABEL)
        Connectable.Kind.HIERARCHICAL_LABEL -> labelClaim(item, NameSource.HIERARCHICAL_LABEL)
        else -> null
    }

    private fun claim(source: NameSource, item: PlacedId, name: String) = Claim(
        source,
        item,
        if (source.isOfWholeDesign) "" else path,
        name,
        depth = place.path.steps.size,
        bus = buses.parse(name),
    )

    private fun labelClaim(item: Connectable, source: NameSource): Claim {
        val label = item.item as Label
        return claim(source, PlacedId(place, label.id), forNet(texts.shown(label.text, TextOwner.OfLabel(at, label))))
    }

    private fun sheetPinClaim(item: Connectable): Claim? {
        val pin = item.sheetPin ?: return null
        val sheet = item.item as Sheet
        val owner = inside.getOrPut(sheet.id) { texts.symbols.schematic.hierarchy[at.path + sheet.id] }
            ?.let { TextOwner.OfSheetPin(it, pin) } ?: TextOwner.OfSheet(at)
        return claim(NameSource.SHEET_PIN, PlacedId(place, pin.id), forNet(texts.shown(pin.name, owner)))
            .copy(isOutput = pin.shape == LabelShape.OUTPUT, inside = insideOf(sheet))
    }

    private fun pinClaim(pin: SymbolPin, id: PlacedId): Claim? {
        val symbol = PlacedSymbol(at, pin.symbol)
        val scope = pin.power
        if (scope != null) {
            val source = if (scope == PowerScope.GLOBAL) NameSource.GLOBAL_POWER else NameSource.LOCAL_POWER
            val value = if (pin.isOfPowerSymbol) texts.value(symbol) else pin.library.name
            return claim(source, id, forNet(value))
                .copy(isOfGlobalPower = pin.isOfPowerSymbol && scope == PowerScope.GLOBAL, isOfLocalPower = scope == PowerScope.LOCAL)
        }
        val owner = owners.getOrPut(pin.symbol.id) { ownerOf(symbol) }
        if (owner.reference.startsWith('#') || texts.symbols.ownAttributes(symbol).isExcludedFromBoard) return null
        val library = texts.symbols.drawn(symbol)
        val isUnconnected = pin.type == PinType.NO_CONNECT
        return claim(NameSource.PIN, id, netNameOf(pin, owner, isUnconnected)).copy(
            nameAlone = netNameOf(pin, owner, isAlone = true),
            isOfGlobalPower = library?.power == PowerScope.GLOBAL,
            isOfLocalPower = library?.power == PowerScope.LOCAL,
            bus = null,
        )
    }

    private fun ownerOf(symbol: PlacedSymbol): PinOwner = if (symbol.instance == null) {
        PinOwner(symbol.symbol.id, "", "")
    } else {
        PinOwner(
            symbol.symbol.id,
            texts.symbols.reference(symbol, withUnit = false),
            texts.symbols.reference(symbol),
        )
    }

    private fun classesOf(label: Label): List<String> = label.fields.filter { it.name == NET_CLASS_FIELD }
        .map { texts.shown(it.text, TextOwner.OfLabel(at, label)) }.filter { it.isNotEmpty() }

    private fun forNet(text: String) = escaped(text, EscapeFor.NET_NAME)

    companion object {
        /** The field of a label that puts its net into a class. */
        const val NET_CLASS_FIELD = "Netclass"
    }
}

/** Whether a label of this can give a class to a net. */
val Schematic.hasLabelClasses: Boolean
    get() = files.values.any { file ->
        file.items.items.any { item ->
            item is Label && item.fields.any { it.name == SubnetBuilder.NET_CLASS_FIELD && it.text.isNotEmpty() }
        }
    }

private fun SchematicTexts.value(symbol: PlacedSymbol): String =
    symbol.symbol.field(FieldKind.VALUE)?.let { shown(TextOwner.OfSymbol(symbol), it) }.orEmpty()
