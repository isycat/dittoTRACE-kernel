package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.UnusedRings
import dittotrace.board.Via
import dittotrace.model.Command
import dittotrace.model.Outcome

/** What several items say of a property they all have: one [value], or others where it [isMixed]. */
data class SharedValue(val value: Any?, val isMixed: Boolean)

/** The properties that all of [bearers] have as they are now, with what they say of them. */
fun Board.sharedProperties(bearers: Collection<PropertyBearer>): Map<ItemProperty, SharedValue> {
    val items = bearers.mapNotNull(::find)
    if (items.isEmpty()) return emptyMap()
    val shared = LinkedHashMap<ItemProperty, SharedValue>()
    for (property in ItemProperty.entries) {
        val values = items.map { item -> property.accesses.valueOf(item) ?: return@map null }
        if (null in values) continue
        val value = values.first()?.value
        shared[property] = if (values.all { it?.value == value }) SharedValue(value, isMixed = false) else SharedValue(null, isMixed = true)
    }
    return shared
}

/** What an item says of a property that it has. */
private class OwnValue(val value: Any?)

private fun Accesses<*>.valueOf(item: Any): OwnValue? =
    PropertyOwner.of(item)?.let(byOwner::get)?.takeIf { it.isOpen(item) }?.let { OwnValue(it.valueOf(item)) }

/** [item] with [value]. Null where the item can not have it. */
private fun Accesses<*>.changed(item: Any, value: Any?): Any? {
    val access = PropertyOwner.of(item)?.let(byOwner::get)?.takeIf { it.isOpen(item) } ?: return null
    return if (access.valueOf(item) == value) item else access.changedToAny(item, value)?.takeIf(access::isRight)
}

/**
 * Gives all of [bearers] the same [value] of [property], as [sharedProperties] and [ItemProperty] have it. Those that do not have the
 * property are passed over. Nothing is done where the value is not right for one that has it, or where something is locked.
 */
data class SetProperty(val bearers: Set<PropertyBearer>, val property: ItemProperty, val value: Any?) : Command<Board> {
    override val name get() = "Change Properties"

    override fun applyTo(design: Board): Outcome<Board> {
        val having = bearers.filter { bearer -> design.find(bearer)?.let { property.accesses.valueOf(it) } != null }
        if (having.isEmpty()) return Outcome.Refused("None of the items has this property", bearers.map { it.key.handle }.distinct())
        return design.refusal(having.map { it.key.handle }.distinct()) ?: changed(design, having)
    }

    private fun changed(design: Board, having: List<PropertyBearer>): Outcome<Board> {
        val wrong = ArrayList<Int>()
        val changed = having.fold(design) { board, bearer ->
            val old = checkNotNull(board.find(bearer))
            val new = property.accesses.changed(old, value)
            if (new == null) wrong += bearer.key.handle
            if (new == null || new === old) board else board.with(bearer, new)
        }
        return if (wrong.isEmpty()) design.orSame(changed) else Outcome.Refused("The value is not right for some items", wrong.distinct())
    }
}

/** Gives several footprints the same texts in their fields, by names. A null takes away a field that is none of the fixed ones. */
data class SetFields(val footprints: Set<Int>, val texts: Map<String, String?>) : Command<Board> {
    override val name get() = "Change Fields"

    override fun applyTo(design: Board): Outcome<Board> {
        design.refusal(footprints)?.let { return it }
        val others = footprints.filter { design.items[it] !is Footprint }
        if (others.isNotEmpty()) return Outcome.Refused("Some items are not footprints", others)
        return design.orSame(design.edited { for (handle in footprints) set(handle, (get(handle) as Footprint).with(texts)) })
    }

    private fun Footprint.with(texts: Map<String, String?>): Footprint {
        val kept = fields.mapNotNull { field ->
            when (val text = if (field.name in texts) texts[field.name] else field.value) {
                null -> field.takeIf { it.name in FIXED }
                else -> field.withValue(text)
            }
        }
        val model = fields.find { it.name == FootprintField.VALUE } ?: return copy(fields = kept)
        val new = texts.filter { (name, text) -> text != null && fields.none { it.name == name } }.map { (name, text) ->
            model.copy(name = name, isVisible = false).withValue(text.orEmpty())
        }
        return copy(fields = kept + new)
    }

    private companion object {
        val FIXED = setOf(FootprintField.REFERENCE, FootprintField.VALUE, FootprintField.DATASHEET, FootprintField.DESCRIPTION)
    }
}

/**
 * All vias and pads with plated holes that have rings on layers where these could go: what to set [ItemProperty.UNUSED_RINGS] of
 * to take out the rings that nothing joins. [handles] narrows it down to some items and what is in them.
 */
fun Board.holesWithSpareRings(handles: Set<Int>? = null, hasVias: Boolean = true, hasPads: Boolean = true): Set<PropertyBearer> {
    val found = LinkedHashSet<PropertyBearer>()
    items.forEach { handle, item ->
        if (handles != null && handle !in handles) return@forEach
        if (hasVias && item is Via && item.stack.unusedRings == UnusedRings.KEEP) found += PropertyBearer(ItemKey(handle))
        if (hasPads && item is Footprint) {
            item.pads.forEachIndexed { i, pad ->
                val isSpare = pad.kind == Pad.Kind.PLATED_HOLE && pad.stack.unusedRings == UnusedRings.KEEP
                if (isSpare) found += PropertyBearer(ItemKey(handle, ItemKey.Part.PAD, i))
            }
        }
    }
    return found
}
