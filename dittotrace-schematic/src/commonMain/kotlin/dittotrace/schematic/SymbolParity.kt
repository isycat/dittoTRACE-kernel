package dittotrace.schematic

import dittotrace.model.LibraryId

/** What counts where the copy of a symbol that a sheet keeps is compared with the one in its library. */
data class SymbolParity(
    /** Fields of the library's symbol that the copy lacks, and those that only the copy has. */
    val hasMissingFields: Boolean = true,
    val hasExtraFields: Boolean = false,
    val hasFieldTexts: Boolean = true,
    val hasFieldVisibility: Boolean = false,
    val hasFieldStyle: Boolean = false,
    val hasFieldPositions: Boolean = false,

    /** Whether names and numbers of pins, and the pins, are shown. */
    val hasPinVisibility: Boolean = false,
    val hasAlternatePins: Boolean = true,
    val hasExcludedFromBoard: Boolean = true,
    val hasNotFitted: Boolean = false,
    val hasExcludedFromParts: Boolean = false,
    val hasExcludedFromPositions: Boolean = true,
) {
    /** Whether [library]'s symbol and the [copy] of it are the same in all that counts. */
    fun isSame(library: LibrarySymbol, copy: LibrarySymbol): Boolean = traits(library) == traits(copy) &&
        areShapesSame(library, copy) && arePinsSame(library.pins, copy.pins) && areFieldsSame(library.fields, copy.fields)

    private fun traits(symbol: LibrarySymbol) = LibrarySymbol(
        LibraryId.NONE,
        unitCount = symbol.unitCount,
        unitNames = symbol.unitNames,
        bodyStyles = symbol.bodyStyles,
        power = symbol.power,
        attributes = Attributes(
            isExcludedFromParts = hasExcludedFromParts && symbol.attributes.isExcludedFromParts,
            isExcludedFromBoard = hasExcludedFromBoard && symbol.attributes.isExcludedFromBoard,
            isExcludedFromPositions = hasExcludedFromPositions && symbol.attributes.isExcludedFromPositions,
            isNotFitted = hasNotFitted && symbol.attributes.isNotFitted,
        ),
        pinNameOffset = symbol.pinNameOffset,
        showsPinNames = hasPinVisibility && symbol.showsPinNames,
        showsPinNumbers = hasPinVisibility && symbol.showsPinNumbers,
        hasLockedUnits = symbol.hasLockedUnits,
        keywords = symbol.keywords,
        footprintFilters = symbol.footprintFilters,
        footprints = symbol.footprints,
        pinMaps = symbol.pinMaps,
    )

    private fun shapes(symbol: LibrarySymbol): List<LibraryGraphic> {
        val sorted = symbol.items.filterIsInstance<LibraryGraphic>().sortedWith(SHAPE_ORDER)
        return sorted.filterIndexed { i, shape -> i == 0 || SHAPE_ORDER.compare(sorted[i - 1], shape) != 0 }
    }

    private fun areShapesSame(library: LibrarySymbol, copy: LibrarySymbol): Boolean {
        val first = shapes(library)
        val second = shapes(copy)
        return first.size == second.size && first.indices.all { LibraryItemOrder.compare(first[it], second[it]) == 0 }
    }

    private fun arePinsSame(library: List<LibraryPin>, copy: List<LibraryPin>): Boolean {
        if (library.size != copy.size) return false
        val left = copy.groupByTo(HashMap()) { it.number }
        return library.all { pin ->
            val candidates = left[pin.number].orEmpty()
            val same = candidates.find { isAlternative(pin, it) && marks(pin) == marks(it) }
            if (same != null) left.getValue(pin.number).remove(same)
            same != null
        }
    }

    private fun isAlternative(a: LibraryPin, b: LibraryPin) = (a.unit == 0 || b.unit == 0 || a.unit == b.unit) &&
        (a.bodyStyle == 0 || b.bodyStyle == 0 || a.bodyStyle == b.bodyStyle)

    private fun marks(pin: LibraryPin) = pin.copy(
        name = "",
        isVisible = !hasPinVisibility || pin.isVisible,
        alternates = if (hasAlternatePins) pin.alternates else emptyMap(),
        unit = 0,
        bodyStyle = 0,
        properties = emptyMap(),
    )

    private fun areFieldsSame(library: List<Field>, copy: List<Field>): Boolean {
        for (field in library) {
            val other = copy.find { isSameField(field, it) }
            if (other == null) {
                if (hasMissingFields) return false
            } else if (marks(field) != marks(other)) {
                return false
            }
        }
        return !hasExtraFields || copy.all { field -> library.any { isSameField(field, it) } }
    }

    private fun isSameField(a: Field, b: Field) = if (a.kind == FieldKind.USER) a.name == b.name else a.kind == b.kind

    private fun marks(field: Field) = listOf(
        if (hasFieldTexts && field.kind != FieldKind.REFERENCE) field.text else null,
        if (hasFieldStyle) field.content.copy(text = "") else null,
        if (hasFieldVisibility) field.isVisible to field.isNameShown else null,
        if (hasFieldPositions) field.at else null,
        field.isPrivate,
    )

    private companion object {
        val SHAPE_ORDER = compareBy<LibraryGraphic> { it.unit }.thenBy { it.bodyStyle }.then(LibraryItemOrder)
    }
}
