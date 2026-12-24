package dittotrace.board.rules

import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.geometry.collides
import dittotrace.model.LayerSet

/** Which group of tied pads each pad number is in. */
internal fun Footprint.tieGroups(): Map<String, Int> {
    val known = pads.mapTo(HashSet()) { it.number }
    val groups = HashMap<String, Int>()
    netTies.forEachIndexed { i, tie -> padNumbers(tie).filter { it in known }.forEach { groups[it] = i } }
    return groups
}

/** The pad numbers in a text such as `1, 2`. A comma that is part of a number has a backslash before it. */
internal fun padNumbers(text: String): List<String> {
    val numbers = ArrayList<String>()
    val number = StringBuilder()
    var isEscaped = false
    for (c in text) {
        when {
            isEscaped -> number.append(c)
            c == ',' -> {
                numbers += number.toString().trim()
                number.clear()
            }
            c != '\\' -> number.append(c)
        }
        isEscaped = !isEscaped && c == '\\'
    }
    return (numbers + number.toString().trim()).filter { it.isNotEmpty() }
}

/** The nets that each pad and each copper shape of a net tie is joined to. */
internal fun tiedNets(footprint: FootprintItem, enabled: LayerSet): Map<ItemKey, Set<Int>> {
    val groups = footprint.item.tieGroups()
    val nets = HashMap<ItemKey, MutableSet<Int>>()
    val shapes = footprint.parts.filter { it.item is BoardShape }
    val byGroup = footprint.parts.filterIsInstance<PadItem>().groupBy { groups[it.item.number] }
    for ((group, pads) in byGroup) {
        if (group == null || pads.size < 2) continue
        val all = pads.mapTo(HashSet()) { it.net }
        for (pad in pads) {
            nets[pad.key] = all
            for (shape in shapes) {
                val common = shape.layers and enabled and LayerSet.ALL_COPPER
                val isTouched = common.any { layer ->
                    val copper = shape.shape(layer)
                    copper != null && pad.placed.shape(layer).collides(copper, 0, null)
                }
                if (isTouched) nets.getOrPut(shape.key, ::HashSet) += all
            }
        }
    }
    return nets
}
