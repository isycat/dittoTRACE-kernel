package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Label
import dittotrace.schematic.Schematic

/**
 * Puts a copy of [items] on their sheet, moved by [by], with the last number in each of their labels [step] higher. A number that
 * would fall below zero stays as it is. The copies have the highest handles of the sheet, so that they can be repeated in turn.
 */
data class RepeatItems(
    val path: String,
    val items: Set<Int>,
    val by: Point,
    val seed: Uuid,
    val step: Int = 1,
    val numbers: PastedNumbers = PastedNumbers.UNIQUE,
) : Command<Schematic> {
    override val name get() = "Repeat Item"

    override fun applyTo(design: Schematic): Outcome<Schematic> {
        val place = design.hierarchy.showing(path).firstOrNull() ?: return Outcome.Refused("No sheet shows $path")
        val file = checkNotNull(design.files[path])
        val missing = items.filter { file.items.find(it) == null }
        if (missing.isNotEmpty()) return Outcome.Refused("Some items are not on the sheet", missing)
        val copied = design.copied(place, items)
        val counted = copied.items.map { item ->
            if (item is Label) item.copy(content = item.content.copy(text = countedOn(item.text, step))) else item
        }
        return PasteItems(path, copied.copy(items = counted), by, seed, numbers).applyTo(design)
    }
}

/** [text] with the last number in it changed by [step], as many digits long as it was. */
internal fun countedOn(text: String, step: Int): String {
    val end = text.indexOfLast { it in '0'..'9' } + 1
    val start = text.substring(0, end).trimEnd { it in '0'..'9' }.length
    val number = text.substring(start, end).toLongOrNull()?.plus(step)?.takeIf { it >= 0 } ?: return text
    return text.substring(0, start) + number.toString().padStart(end - start, '0') + text.substring(end)
}
