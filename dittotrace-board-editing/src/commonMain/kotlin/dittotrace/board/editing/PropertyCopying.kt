package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardTable
import dittotrace.board.BoardTableCell
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.GeneratedTable
import dittotrace.board.ItemKey
import dittotrace.board.TableBody
import dittotrace.board.find
import dittotrace.board.replace

/** What properties are copied from or to: an item of a board or a part of a footprint, or the [cell] with that number of a table there. */
data class PropertyBearer(val key: ItemKey, val cell: Int? = null)

/** The [board] with properties copied. Nothing was copied to a target of [refused], since it can not have that property as it is. */
class CopiedProperties(val board: Board, val refused: Map<PropertyBearer, ItemProperty>)

/** This board with those of [properties] that [source] has given to each of [targets], as far as it can have them. */
fun Board.withPropertiesCopied(
    source: PropertyBearer,
    targets: Collection<PropertyBearer>,
    properties: Set<ItemProperty> = ItemProperty.USUAL,
): CopiedProperties {
    val from = find(source) ?: return CopiedProperties(this, emptyMap())
    val refused = LinkedHashMap<PropertyBearer, ItemProperty>()
    val board = targets.fold(this) { board, target ->
        val to = board.find(target)
        val copy = if (to == null || target == source) null else copyOfProperties(from, to, properties)
        copy?.refused?.let { refused[target] = it }
        if (copy == null || copy.changed.isEmpty()) board else board.with(target, copy.item)
    }
    return CopiedProperties(board, refused)
}

/** What [bearer] stands for, null where there is no such thing. A field is itself, not only its text. */
internal fun Board.find(bearer: PropertyBearer): Any? {
    val item = if (bearer.key.part == ItemKey.Part.FIELD) {
        (items.find(bearer.key.handle) as? Footprint)?.fields?.getOrNull(bearer.key.index)
    } else {
        items.find(bearer.key)
    }
    return if (bearer.cell == null) item else item?.tableBody()?.cells?.getOrNull(bearer.cell)
}

private fun Any.tableBody(): TableBody? = (this as? BoardTable)?.body ?: (this as? GeneratedTable)?.body

internal fun Board.with(bearer: PropertyBearer, new: Any): Board {
    if (bearer.cell != null) {
        val table = checkNotNull(items.find(bearer.key))
        val body = checkNotNull(table.tableBody()).run { copy(cells = cells.withAt(bearer.cell, new as BoardTableCell)) }
        val changed = if (table is GeneratedTable) table.copy(body = body) else (table as BoardTable).copy(body = body)
        return edited { replace(bearer.key, changed) }
    }
    if (new !is FootprintField) return edited { replace(bearer.key, new as BoardItem) }
    return edited {
        val footprint = get(bearer.key.handle) as Footprint
        set(bearer.key.handle, footprint.copy(fields = footprint.fields.withAt(bearer.key.index, new)))
    }
}

private fun <T> List<T>.withAt(index: Int, new: T): List<T> = mapIndexed { i, old -> if (i == index) new else old }

/** The [item] with properties copied, which [changed] it. It is as it was where [refused] is not right for it. */
internal class ItemCopy(val item: Any, val changed: Set<ItemProperty>, val refused: ItemProperty? = null)

/**
 * The item [to] with those of [properties] that [from] has given to it. One can open the item to others, as the mode of a zone does,
 * so they are tried until none is left that can be set. Whether they are right is seen when all are set. Between items of one kind
 * one that is not right refuses the copy, between others it is left out.
 */
internal fun copyOfProperties(from: Any, to: Any, properties: Set<ItemProperty>): ItemCopy {
    val source = PropertyOwner.of(from)
    val owner = PropertyOwner.of(to)
    if (source == null || owner == null) return ItemCopy(to, emptySet())
    val given = ItemProperty.between(source, owner).filter { it in properties }
        .mapNotNull { it.accesses.given(it, from, owner) }
    val waiting = given.toMutableList()
    val set = ArrayList<GivenProperty<*>>()
    var staged = to
    do {
        val next = waiting.filter { it.isOpen(staged) }.onEach { if (it.isOpen(staged)) staged = it.on(staged) }
        waiting -= next
        set += next
    } while (next.isNotEmpty())
    val kept = set.filter { it.isOpen(staged) }
    val wrong = kept.filterNot { it.isRight(staged) }
    if (wrong.isNotEmpty() && source == owner) return ItemCopy(to, emptySet(), wrong.first().property)
    val changing = (kept - wrong).filterNot { it.isOn(to) }
    return ItemCopy(changing.fold(to) { item, property -> property.on(item) }, changing.mapTo(LinkedHashSet()) { it.property })
}

/** The [value] of a [property] for an item with this [access] to it. */
private class GivenProperty<V>(val property: ItemProperty, private val value: V, private val access: Access<*, V>) {
    fun isOpen(item: Any): Boolean = access.isOpen(item)

    fun isRight(item: Any): Boolean = access.isRight(item)

    fun isOn(item: Any): Boolean = access.valueOf(item) == value

    fun on(item: Any): Any = access.changed(item, value)
}

/** What [from] gives to an item of the kind [to], null where the property does not count for it. */
private fun <V> Accesses<V>.given(property: ItemProperty, from: Any, to: PropertyOwner): GivenProperty<V>? {
    val access = PropertyOwner.of(from)?.let { byOwner[it] }?.takeIf { it.isOpen(from) } ?: return null
    return GivenProperty(property, access.valueOf(from), byOwner.getValue(to))
}
