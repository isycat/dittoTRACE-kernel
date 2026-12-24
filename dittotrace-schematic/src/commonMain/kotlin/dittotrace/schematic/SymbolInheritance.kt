package dittotrace.schematic

import dittotrace.model.EmbeddedFiles

/**
 * This symbol with all it takes from those it is made from, so that it stands alone. [symbolOf] finds a symbol of the same
 * library by name. Null where one is missing or is made from itself.
 */
fun LibrarySymbol.whole(symbolOf: (String) -> LibrarySymbol?): LibrarySymbol? {
    val names = hashSetOf(name)
    var chosen = listOf(this)
    while (true) {
        val parent = chosen.last().parent ?: break
        if (!names.add(parent)) return null
        chosen = chosen + (symbolOf(parent) ?: return null)
    }
    return chosen.reduceRight { symbol, root -> symbol.over(root) }
}

/** This symbol where [root] is the whole of the one it is made from. */
private fun LibrarySymbol.over(root: LibrarySymbol): LibrarySymbol {
    val hasMaps = pinMaps.isNotEmpty() || footprints.isNotEmpty()
    return root.copy(
        id = id,
        fields = fields.over(root.fields),
        keywords = keywords.ifEmpty { root.keywords },
        footprintFilters = footprintFilters.ifEmpty { root.footprintFilters },
        footprints = if (hasMaps) footprints else root.footprints,
        pinMaps = if (hasMaps) pinMaps else root.pinMaps,
        files = EmbeddedFiles(root.files.files + files.files, root.files.hasFonts || files.hasFonts),
    )
}

private fun List<Field>.over(others: List<Field>): List<Field> {
    val own = filter { it.kind == FieldKind.USER || it.text.isNotEmpty() }
    val replaced = others.map { own.like(it) ?: it }
    return replaced + filter { others.like(it) == null }
}

/** The field of the same purpose as [field], and of the same name where that says what it is for. */
fun List<Field>.like(field: Field): Field? = find { it.kind == field.kind && (it.kind != FieldKind.USER || it.name == field.name) }

/** What fields are given again from those of a library symbol. */
data class FieldUpdate(
    /** The names of the fields to update; null for all of them. */
    val names: Set<String>? = null,
    val text: Boolean = true,

    /** Whether a text is emptied where the library has none. */
    val emptyText: Boolean = false,
    val visibility: Boolean = true,
    val look: Boolean = true,
    val places: Boolean = true,

    /** Whether fields that the library symbol does not have go. */
    val removesOthers: Boolean = false,
) {
    fun isFor(field: Field): Boolean = names == null || field.name in names
}

/**
 * These fields with what [update] takes from [others], those of a library symbol. Fields that are not here yet are added.
 * [placed] says where a place of the library symbol is.
 */
fun List<Field>.updatedFrom(others: List<Field>, update: FieldUpdate, placed: (Field) -> Field = { it }): List<Field> {
    val own = mapNotNull { field ->
        if (!update.isFor(field) && !field.isPrivate) return@mapNotNull field
        val other = others.like(field)
        if (other != null) {
            field.updatedFrom(placed(other), update)
        } else {
            field.takeIf { it.kind != FieldKind.USER || !update.removesOthers }
        }
    }
    val added = others.filter { it.kind == FieldKind.USER && update.isFor(it) && own.like(it) == null }
    return own + added.map(placed)
}

private fun Field.updatedFrom(other: Field, update: FieldUpdate): Field {
    val takesText = if (other.text.isEmpty()) update.emptyText else update.text
    val style = if (update.look) other.content else content
    return copy(
        content = style.copy(text = if (takesText) other.text else text),
        at = if (update.places) other.at else at,
        isPrivate = other.isPrivate,
        isVisible = if (update.visibility) other.isVisible else isVisible,
        isNameShown = if (update.look) other.isNameShown else isNameShown,
        canAutoplace = if (update.look) other.canAutoplace else canAutoplace,
    )
}

/** This symbol with what [update] takes from the fields of [parent], the whole of the one it is made from. */
fun LibrarySymbol.withFieldsOf(parent: LibrarySymbol, update: FieldUpdate): LibrarySymbol =
    copy(fields = fields.updatedFrom(parent.fields, update).fixedFirst())
