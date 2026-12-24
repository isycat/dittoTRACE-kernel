package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.FootprintVariant

/** The name that a variant called [name], in capitals or not, has on this board. Null where there is none. */
fun Board.variantName(name: String): String? = variants.keys.find { it.equals(name, ignoreCase = true) }

/** This with the variant [name] and what is said of it. One that is there already keeps its name. */
fun Board.withVariant(name: String, description: String = ""): Board {
    require(name.isNotEmpty()) { "The board itself is the variant without a name" }
    return copy(variants = variants + ((variantName(name) ?: name) to description))
}

/** This without the variant [name], of which its footprints say nothing any longer. */
fun Board.withoutVariant(name: String): Board {
    val known = variantName(name) ?: return this
    return copy(variants = variants - known).withFootprintVariants { variants ->
        variants.filterKeys { !it.equals(known, ignoreCase = true) }
    }
}

/** This with the variant [name] called [new]. Null where another has that name or there is no such variant. */
fun Board.withRenamedVariant(name: String, new: String): Board? {
    val known = variantName(name) ?: return null
    if (new.isEmpty() || (variantName(new) ?: known) != known) return null
    return copy(
        variants = variants.entries.associate {
            (
                if (it.key ==
                    known
                ) {
                    new
                } else {
                    it.key
                }
                ) to it.value
        },
    ).withFootprintVariants { variants ->
        variants.entries.associate { (if (it.key.equals(known, ignoreCase = true)) new else it.key) to it.value }
    }
}

private fun Board.withFootprintVariants(change: (Map<String, FootprintVariant>) -> Map<String, FootprintVariant>): Board = edited {
    items.forEach { handle, item ->
        if (item !is Footprint || item.variants.isEmpty()) return@forEach
        val changed = change(item.variants)
        if (changed != item.variants) set(handle, item.copy(variants = changed))
    }
}
