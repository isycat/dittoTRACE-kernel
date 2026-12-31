package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Uuid

/**
 * Puts all of [piece] on the board under new ids. What the board has no layer for is left out, and it is refused where that is
 * everything.
 */
data class PasteItems(val piece: Board, val seed: Uuid, val pasting: Pasting = Pasting()) : Command<Board> {
    override val name get() = "Paste"

    override fun applyTo(design: Board): Outcome<Board> {
        if (piece.items.isEmpty()) return Outcome.Done(design)
        val pasted = design.withPasted(piece, seed.toRandom(), pasting)
        if (pasted.ids.isEmpty()) return Outcome.Refused("The board has none of the layers of what is pasted")
        return Outcome.Done(pasted.board)
    }
}

/** Puts copies of items where they are, in the groups that they are in. */
data class DuplicateItems(val items: Set<Int>, val seed: Uuid) : Command<Board> {
    override val name get() = "Duplicate"

    override fun applyTo(design: Board): Outcome<Board> =
        design.missing(items) ?: design.orSame(design.withCopies(items.map { design.items[it].id }, seed.toRandom()).board)
}

/** Puts items and copies of them at all places of [array]. The items themselves take the first place. */
data class MakeArray(
    val items: List<Int>,
    val array: ItemArray,
    val seed: Uuid,
    val numbering: ArrayNumbering? = null,
    val references: PastedReferences = PastedReferences.KEEP,
) : Command<Board> {
    override val name get() = "Create Array"

    override fun applyTo(design: Board): Outcome<Board> {
        design.missing(items)?.let { return it }
        if (array.size < 1) return Outcome.Refused("The array has no places")
        val ids = items.map { design.items[it].id }
        return design.orSame(design.withArray(ids, array, seed.toRandom(), numbering, references).board)
    }
}

/** Lays items out in [array], from the place of the first one on. Those that it has no place for stay. */
data class ArrangeItems(val items: List<Int>, val array: ItemArray) : Command<Board> {
    override val name get() = "Arrange"

    override fun applyTo(design: Board): Outcome<Board> =
        design.refusal(items) ?: design.orSame(design.withArranged(items.map { design.items[it].id }, array))
}

/** Gives each of the [targets] those of [properties] that [source] has. It is refused where one of them can not have them. */
data class CopyProperties(
    val source: PropertyBearer,
    val targets: List<PropertyBearer>,
    val properties: Set<ItemProperty> = ItemProperty.USUAL,
) : Command<Board> {
    override val name get() = "Copy Properties"

    override fun applyTo(design: Board): Outcome<Board> {
        design.missing((targets + source).map { it.key.handle })?.let { return it }
        val copied = design.withPropertiesCopied(source, targets, properties)
        if (copied.refused.isEmpty()) return design.orSame(copied.board)
        return Outcome.Refused("Some items can not have those properties", copied.refused.keys.map { it.key.handle }.distinct())
    }
}

/** Gives footprints new numbers by where they are. It is refused where two would have one reference. */
data class RenumberFootprints(val how: Renumbering = Renumbering()) : Command<Board> {
    override val name get() = "Renumber"

    override fun applyTo(design: Board): Outcome<Board> {
        val numbered = design.renumbered(how)
        if (numbered.duplicates.isEmpty()) return design.orSame(numbered.board)
        return Outcome.Refused("More than one footprint would be ${numbered.duplicates.sorted().joinToString()}")
    }
}

/** Gives those of the footprints whose references others have too the next numbers that are free. */
data class RenumberDuplicates(val items: Set<Int>) : Command<Board> {
    override val name get() = "Renumber Duplicates"

    override fun applyTo(design: Board): Outcome<Board> =
        design.missing(items) ?: design.orSame(design.withDuplicatesRenumbered(items.map { design.items[it].id }))
}
