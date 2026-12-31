package dittotrace.schematic.editing

import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.schematic.Attributes
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import dittotrace.schematic.find
import dittotrace.schematic.fixedFirst
import dittotrace.schematic.named

/** A symbol by the path of its file and its handle there. */
data class SymbolSpot(val file: String, val handle: Int)

/** One of the [Attributes] of a symbol. */
enum class SymbolAttribute(internal val read: (Attributes) -> Boolean, internal val with: Attributes.(Boolean) -> Attributes) {
    NOT_IN_SIMULATION({ it.isExcludedFromSimulation }, { copy(isExcludedFromSimulation = it) }),
    NOT_IN_PARTS({ it.isExcludedFromParts }, { copy(isExcludedFromParts = it) }),
    NOT_ON_BOARD({ it.isExcludedFromBoard }, { copy(isExcludedFromBoard = it) }),
    NOT_IN_POSITIONS({ it.isExcludedFromPositions }, { copy(isExcludedFromPositions = it) }),
    NOT_FITTED({ it.isNotFitted }, { copy(isNotFitted = it) }),
}

/** What several symbols have in common. A null says that they differ: some have another text or none, or are not marked alike. */
data class SharedByMany(val texts: Map<String, String?>, val attributes: Map<SymbolAttribute, Boolean?>)

/** What the fields and attributes of the symbols at [spots] say, for all fields that at least one has, but not their references. */
fun Schematic.sharedByMany(spots: Collection<SymbolSpot>): SharedByMany {
    val symbols = spots.mapNotNull(::symbolAt)
    val names = symbols.flatMap { symbol -> symbol.fields.filter { it.kind != FieldKind.REFERENCE }.map { it.name } }.distinct()
    return SharedByMany(
        names.associateWith { name -> symbols.map { it.fields.named(name)?.text }.distinct().singleOrNull() },
        SymbolAttribute.entries.associateWith { one -> symbols.map { one.read(it.attributes) }.distinct().singleOrNull() },
    )
}

private fun Schematic.symbolAt(spot: SymbolSpot): Symbol? = files[spot.file]?.items?.find(spot.handle) as? Symbol

/**
 * Gives all symbols at [spots] the same [texts] in their fields, by names, and marks them alike. A null takes a field away that
 * has no fixed name. References are not changed like this, as each symbol has its own.
 */
data class EditSymbols(
    val spots: Set<SymbolSpot>,
    val texts: Map<String, String?> = emptyMap(),
    val attributes: Map<SymbolAttribute, Boolean> = emptyMap(),
) : Command<Schematic> {
    override val name get() = "Edit Symbols"

    override fun applyTo(design: Schematic): Outcome<Schematic> {
        val locked = spots.filter { design.symbolAt(it)?.isLocked == true }.map { it.handle }
        return when {
            spots.any { design.symbolAt(it) == null } -> Outcome.Refused("Some items are not symbols on their sheets")
            FieldKind.REFERENCE.fixedName in texts -> Outcome.Refused("Symbols cannot share a reference")
            locked.isNotEmpty() -> Outcome.Refused("Some items are locked", locked)
            else -> Outcome.Done(spots.groupBy({ it.file }, { it.handle }).entries.fold(design) { now, (path, all) -> now.with(path, all) })
        }
    }

    private fun Schematic.with(path: String, handles: List<Int>): Schematic {
        val file = files.getValue(path)
        val changed = handles.associateWith { (file.items[it] as Symbol).edited() }.filter { (handle, new) -> new != file.items[handle] }
        return if (changed.isEmpty()) {
            this
        } else {
            withFile(
                path,
                file.copy(
                    items = file.items.edited {
                        for ((handle, new) in changed) set(handle, new)
                    },
                ),
            )
        }
    }

    private fun Symbol.edited(): Symbol = copy(
        fields = fields.mapNotNull(::edited) + missing(),
        attributes = attributes.let { old -> this@EditSymbols.attributes.entries.fold(old) { now, (one, isOn) -> one.with(now, isOn) } },
    ).let { if (it.fields.size == fields.size) it else it.copy(fields = it.fields.fixedFirst()) }

    private fun edited(field: Field): Field? = when {
        field.name !in texts -> field
        field.kind == FieldKind.USER -> texts[field.name]?.let(field::withText)
        else -> field.withText(texts[field.name].orEmpty())
    }

    /** The fields that this symbol gets, hidden, written like its value. */
    private fun Symbol.missing(): List<Field> {
        val model = fields.find(FieldKind.VALUE) ?: fields.firstOrNull() ?: return emptyList()
        return texts.mapNotNull { (name, text) ->
            if (text == null || fields.named(name) != null) return@mapNotNull null
            val kind = FieldKind.OF_SYMBOLS.find { it.fixedName == name } ?: FieldKind.USER
            model.copy(kind = kind, name = name, at = at, isVisible = false, properties = emptyMap()).withText(text)
        }
    }
}
