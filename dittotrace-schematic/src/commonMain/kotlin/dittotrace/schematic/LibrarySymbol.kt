package dittotrace.schematic

import dittotrace.model.EmbeddedFiles
import dittotrace.model.LibraryId

/** Where a power symbol's net reaches: the whole design, or the sheet it is on. */
enum class PowerScope { GLOBAL, LOCAL }

/** The ways a symbol can be drawn. */
sealed interface BodyStyles {
    val count: Int

    data object One : BodyStyles {
        override val count: Int get() = 1
    }

    /** The usual one, and the one De Morgan's law turns it into. */
    data object DeMorgan : BodyStyles {
        override val count: Int get() = 2
    }

    data class Named(val names: List<String>) : BodyStyles {
        override val count: Int get() = maxOf(1, names.size)
    }
}

/**
 * A symbol of a library. One with a [parent] is that symbol with other fields: it has no items of its own.
 */
data class LibrarySymbol(
    val id: LibraryId,
    val fields: List<Field> = emptyList(),
    val items: List<LibraryItem> = emptyList(),
    val parent: String? = null,
    val unitCount: Int = 1,
    val unitNames: Map<Int, String> = emptyMap(),
    val bodyStyles: BodyStyles = BodyStyles.One,
    val power: PowerScope? = null,
    val attributes: Attributes = Attributes.NONE,
    val pinNameOffset: Int = DEFAULT_PIN_NAME_OFFSET,
    val showsPinNames: Boolean = true,
    val showsPinNumbers: Boolean = true,
    val hasLockedUnits: Boolean = false,
    val joinsPinsOfOneNumber: Boolean = false,
    val joinedPins: List<Set<String>> = emptyList(),
    val keywords: String = "",
    val footprintFilters: List<String> = emptyList(),
    val footprints: List<AssociatedFootprint> = emptyList(),
    val pinMaps: List<PinMap> = emptyList(),
    val files: EmbeddedFiles = EmbeddedFiles.NONE,
) {
    val name: String get() = id.name
    val isPower: Boolean get() = power != null
    val pins: List<LibraryPin> get() = items.filterIsInstance<LibraryPin>()

    fun field(kind: FieldKind): Field? = fields.find(kind)

    /** What [unit] is drawn from in [bodyStyle], with what is in all of them. */
    fun items(unit: Int, bodyStyle: Int): List<LibraryItem> =
        items.filter { (it.unit == 0 || it.unit == unit) && (it.bodyStyle == 0 || it.bodyStyle == bodyStyle) }

    /** This symbol in the order it is written in, without the items of body styles it does not have. */
    fun ordered(): LibrarySymbol = copy(
        fields = fields.fixedFirst(),
        items = items.filter { it.bodyStyle <= bodyStyles.count }.sortedWith(ITEM_ORDER),
    )

    companion object {
        /** 20 thousandths of an inch. */
        const val DEFAULT_PIN_NAME_OFFSET: Int = 5080

        private val ITEM_ORDER = compareBy<LibraryItem> { it.unit }.thenBy { it.bodyStyle }.then(LibraryItemOrder)
    }
}
