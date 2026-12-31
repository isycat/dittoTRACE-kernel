package dittotrace.drawing.format

import dittotrace.model.Uuid
import dittotrace.yaml.ValueKind

/** A line with what every item can say after all else. */
open class ItemForm(start: String = "") : Words(start) {
    val isLocked = lastWord("locked", ValueKind.NONE)
    val id = lastWord("id", ValueKind.ID)
}

/** The name of an item: its id, after that of the part, symbol or sheet it is in where it is in one. */
data class ItemName(val part: Uuid?, val id: Uuid) : Comparable<ItemName> {
    override fun compareTo(other: ItemName): Int = compareValuesBy(this, other, { it.part }, { it.id })

    override fun toString(): String = if (part == null) id.toString() else "$part/$id"

    companion object {
        fun parse(text: String): ItemName? {
            val (part, id) = text.split('/', limit = 2).let { if (it.size == 2) Uuid.parse(it[0]) to it[1] else null to it[0] }
            return Uuid.parse(id)?.takeIf { part != null || '/' !in text }?.let { ItemName(part, it) }
        }
    }
}

val ITEM_NAME: ValueKind<ItemName> =
    ValueKind("item", { word(it.toString()) }, { word().let { ItemName.parse(it) ?: fail("'$it' is no id of an item") } })
