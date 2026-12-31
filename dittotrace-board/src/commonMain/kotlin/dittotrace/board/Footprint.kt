package dittotrace.board

import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.EmbeddedFiles
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.UuidPath

/** The copper and drawings for a part. All that is in it is in a frame of its own, which [transform] puts on the board. */
data class Footprint(
    override val id: Uuid,
    val source: LibraryId,
    /** The side the footprint is on, the front or the back copper. */
    override val layer: Layer,
    val transform: Transform = Transform(),
    val fields: List<FootprintField> = emptyList(),
    val pads: List<Pad> = emptyList(),
    val drawings: List<BoardDrawing> = emptyList(),
    val points: List<ReferencePoint> = emptyList(),
    val zones: List<Zone> = emptyList(),
    val groups: List<Group> = emptyList(),
    val constraints: List<Constraint> = emptyList(),
    val description: String = "",
    val keywords: String = "",
    /** The height of the part; 0 where it is not known. */
    val height: Int = 0,
    val origin: SchematicOrigin = SchematicOrigin(),
    val componentClasses: List<String> = emptyList(),
    val overrides: FootprintOverrides = FootprintOverrides(),
    val mounting: Mounting? = null,
    val attributes: Set<Attribute> = emptySet(),
    /** The copper layers the footprint is made for, where it is not for any number of them. */
    val stackup: LayerSet? = null,
    /** Layers that are only seen where the footprint is edited. */
    val privateLayers: LayerSet = LayerSet.NONE,
    /** Pads that the footprint may join, each group as numbers with commas between. */
    val netTies: List<String> = emptyList(),
    val sameNumbersAreJoined: Boolean = false,
    val jumpers: List<Set<String>> = emptyList(),
    val variants: Map<String, FootprintVariant> = emptyMap(),
    val embedded: EmbeddedFiles = EmbeddedFiles.NONE,
    val models: List<PartModel> = emptyList(),
    /** Remarks that stand before the footprint in its file. */
    val comments: List<String> = emptyList(),
    val isPlaced: Boolean = false,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LayerItem {
    enum class Mounting { THROUGH_HOLE, SURFACE }

    enum class Attribute {
        BOARD_ONLY,
        NOT_IN_POSITION_FILES,
        NOT_IN_BOM,
        NOT_IN_SIMULATION,
        WITHOUT_COURTYARD,
        NOT_FITTED,
        ALLOWS_MASK_BRIDGES,
    }

    val at: Point get() = transform.offset
    val isOnBack: Boolean get() = layer == Layer.BACK_COPPER

    fun field(name: String): FootprintField? = fields.find { it.name == name }

    val reference: String get() = field(FootprintField.REFERENCE)?.value.orEmpty()
    val value: String get() = field(FootprintField.VALUE)?.value.orEmpty()

    operator fun contains(attribute: Attribute): Boolean = attribute in attributes

    /** What differs in the variant called [name], in capitals or not. */
    fun variant(name: String): FootprintVariant? = when {
        name.isEmpty() || variants.isEmpty() -> null
        else -> variants[name] ?: variants.entries.find { it.key.equals(name, ignoreCase = true) }?.value
    }

    /** This as it is in the variant called [name], and as it is where there is no such variant. */
    fun inVariant(name: String): Footprint {
        val varied = variant(name) ?: return this
        val flags = listOf(
            Attribute.NOT_FITTED to varied.isNotFitted,
            Attribute.NOT_IN_BOM to varied.isNotInBom,
            Attribute.NOT_IN_SIMULATION to varied.isNotInSimulation,
            Attribute.NOT_IN_POSITION_FILES to varied.isNotInPositionFiles,
        )
        return copy(
            attributes = attributes.filterTo(HashSet()) { attribute -> flags.none { it.first == attribute && it.second == false } } +
                flags.filter { it.second == true }.map { it.first },
            fields = fields.map { field -> varied.fields[field.name]?.let(field::withValue) ?: field },
        )
    }

    val isNetTie: Boolean get() = netTies.isNotEmpty()

    /** Its parts where they are on the board. */
    val placed: PlacedFootprint by lazy(LazyThreadSafetyMode.PUBLICATION) { PlacedFootprint(this) }

    /** Everything in the footprint. */
    val items: List<BoardItem> get() = fields.map { it.text } + pads + drawings + points + zones + groups + constraints
}

/** Where a footprint comes from in the schematic: the ids of its sheets and its symbol, and the units it has pads for. */
data class SchematicOrigin(
    val path: UuidPath = UuidPath(),
    val sheetName: String = "",
    val sheetFile: String = "",
    /** The patterns of footprint names that suit the symbol. */
    val filters: String = "",
    val units: List<PartUnit> = emptyList(),
)

/** A unit of a part and the numbers of its pins. */
data class PartUnit(val name: String, val pins: List<String>)

/** What a footprint says for its pads in place of the board. */
data class FootprintOverrides(
    val clearance: Int? = null,
    val maskMargin: Int? = null,
    val pasteMargin: Int? = null,
    val pasteMarginRatio: Double? = null,
    val zoneJoin: ZoneJoin? = null,
)

/** What differs of a footprint in a variant of the design. Null stands for what the footprint says. */
data class FootprintVariant(
    val isNotFitted: Boolean? = null,
    val isNotInBom: Boolean? = null,
    val isNotInSimulation: Boolean? = null,
    val isNotInPositionFiles: Boolean? = null,
    val fields: Map<String, String> = emptyMap(),
)
