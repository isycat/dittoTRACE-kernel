package dittotrace.board.sync

import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.model.LibraryId
import dittotrace.model.StackedPins
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.model.isGeneratedNetName
import dittotrace.netlist.Netlist
import dittotrace.netlist.NetlistGroup
import dittotrace.netlist.NetlistPart
import dittotrace.netlist.PartVariant
import dittotrace.schematic.Attributes
import dittotrace.schematic.PinType

/** A pin of a part and the net it is on. */
internal class PartPin(val number: String, val net: String, val function: String, val type: String)

internal const val FOOTPRINT_FIELD = "Footprint"

/** What stands for a value that is not given, as a footprint needs one. */
private const val NO_VALUE = "~"
private const val CLASS_FIELD = "Component Class"

/** The fields that a footprint and its symbol do not share as such. */
internal val OWN_FIELDS = setOf(FootprintField.REFERENCE, FootprintField.VALUE, FOOTPRINT_FIELD, CLASS_FIELD)

/** The fields of a footprint that a symbol can have as well, by name. */
internal val Footprint.sharedFields: List<FootprintField> get() = fields.filter { it.name !in OWN_FIELDS }

/** The word that a pad has for a type of pin. */
internal val PinType.word: String get() = when (this) {
    PinType.POWER_INPUT -> "power_in"
    PinType.POWER_OUTPUT -> "power_out"
    else -> name.lowercase()
}

/** A part of the schematic as a board sees it. All nets are in [design], by name. */
internal class DesignPart(val part: NetlistPart, val pins: List<PartPin>, val design: Set<String>) {
    val reference: String get() = part.reference
    val footprint: LibraryId = LibraryId.parse(part.footprint) ?: LibraryId.NONE

    /** The path to the symbol of the part. */
    val path: UuidPath get() = part.sheet + part.id

    /** The paths to the symbols of all its units. */
    val paths: List<UuidPath> get() = part.paths

    private val byNumber: Map<String, PartPin> = HashMap<String, PartPin>().also { map ->
        for (pin in pins) {
            for (number in listOf(pin.number) + StackedPins.parse(pin.number).takeIf { it.isValid && it.count > 1 }?.expanded().orEmpty()) {
                val known = map[number]
                if (known == null || (!known.isNamed && pin.isNamed)) map[number] = pin
            }
        }
    }

    private val PartPin.isNamed get() = net.isNotEmpty() && !isGeneratedNetName(net)

    /** The pin for the pads numbered [number]: one on a net with a name of its own where the part has several. */
    fun pin(number: String): PartPin? = byNumber[number]

    fun variant(name: String): PartVariant? = if (name.isEmpty()) null else part.variants.find { it.name == name }

    fun attributes(variant: PartVariant?): Attributes = variant?.attributes ?: part.attributes

    fun value(variant: PartVariant?): String = (variant?.text(FootprintField.VALUE) ?: part.value).ifEmpty { NO_VALUE }

    fun footprint(variant: PartVariant?): LibraryId = variant?.footprint ?: footprint

    /** The fields that its footprint is to have as well, by name. */
    fun fields(variant: PartVariant?): Map<String, String> = LinkedHashMap<String, String>().also { map ->
        part.fields.associateTo(map) { it.name to it.text }
        map[FootprintField.DATASHEET] = part.datasheet
        map[FootprintField.DESCRIPTION] = part.description
        variant?.fields?.associateTo(map) { it.name to it.text }
        map.keys.removeAll(OWN_FIELDS)
    }
}

/** The paths to the symbols of all units of this. */
internal val NetlistPart.paths: List<UuidPath> get() = (otherIds + id).map { sheet + it }

internal fun PartVariant.text(field: String): String? = fields.find { it.name == field }?.text

/** The footprint that takes the place of the part's own in this variant. Null where none does. */
internal val PartVariant.footprint: LibraryId? get() = text(FOOTPRINT_FIELD)?.ifEmpty { null }?.let(LibraryId::parse)

/** The parts and groups of a [netlist], found by what a board knows of them. */
internal class Design(val netlist: Netlist) {
    val nets: Set<String> = netlist.nets.mapTo(HashSet()) { it.name }

    val parts: List<DesignPart> = run {
        // Parts can share a reference, so a pin goes to the part that its symbol stands for. Units on other sheets have only the reference.
        val byPath = HashMap<UuidPath, Int>()
        netlist.parts.forEachIndexed { i, part -> part.paths.forEach { byPath.getOrPut(it) { i } } }
        val own = HashMap<Int, MutableList<PartPin>>()
        val pins = HashMap<String, MutableList<PartPin>>()
        for (net in netlist.nets) {
            for (node in net.nodes) {
                val type = node.type.word + if (node.isUnconnected) "+no_connect" else ""
                val part = node.symbol?.let(byPath::get)
                val list = if (part == null) pins.getOrPut(node.reference) { ArrayList() } else own.getOrPut(part) { ArrayList() }
                list += PartPin(node.pad, net.name, node.function, type)
            }
        }
        netlist.parts.mapIndexed { i, part -> DesignPart(part, own[i].orEmpty() + pins[part.reference].orEmpty(), nets) }
    }

    private val byReference = HashMap<String, DesignPart>().also { map -> parts.forEach { map.getOrPut(it.reference) { it } } }
    private val byPath = HashMap<UuidPath, DesignPart>().also { map -> for (part in parts) for (p in part.paths) map.getOrPut(p) { part } }

    fun part(reference: String): DesignPart? = byReference[reference]

    fun part(path: UuidPath): DesignPart? = byPath[path]

    val groups: List<DesignGroup> = netlist.groups.map(::DesignGroup)
    private val groupsById = HashMap<Uuid, DesignGroup>().also { map -> groups.forEach { map.getOrPut(it.id) { it } } }
    private val groupsByPath = HashMap<UuidPath, DesignGroup>().also { map -> groups.forEach { map.getOrPut(it.group.id) { it } } }
    private val parents = HashMap<UuidPath, DesignGroup>().also { map ->
        for (group in groups) for (member in group.group.members) map.getOrPut(member) { group }
    }
    private val groupsOfParts: Map<DesignPart, DesignGroup> = HashMap<DesignPart, DesignGroup>().also { map ->
        // Older netlists name a member by the id of its symbol alone.
        val byId = HashMap<Uuid, DesignPart>()
        for (part in parts) for (id in part.part.otherIds + part.part.id) byId.getOrPut(id) { part }
        for (group in groups) {
            for (member in group.group.members) {
                val part = if (member.steps.size == 1) byId[member.steps.single()] else byPath[member]
                if (part != null) map[part] = group
            }
        }
    }

    fun group(id: Uuid): DesignGroup? = groupsById[id]

    fun group(path: UuidPath): DesignGroup? = groupsByPath[path]

    fun groupOf(part: DesignPart): DesignGroup? = groupsOfParts[part]

    fun parentOf(group: DesignGroup): DesignGroup? = parents[group.group.id]
}

/** A group of the schematic, with the id that stands for it on the board: one for each time its sheet is used. */
internal class DesignGroup(val group: NetlistGroup) {
    val id: Uuid = group.id.steps.singleOrNull() ?: Uuid.ofName(group.id.toString())
}
