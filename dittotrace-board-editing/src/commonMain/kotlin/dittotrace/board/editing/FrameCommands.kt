package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardSetup
import dittotrace.drawing.Paper
import dittotrace.drawing.TitleBlock
import dittotrace.model.Command
import dittotrace.model.Outcome

/** Adds a variant of the board. */
data class AddVariant(val variant: String, val description: String = "") : Command<Board> {
    override val name get() = "Add Variant"

    override fun applyTo(design: Board): Outcome<Board> = when {
        variant.isEmpty() -> Outcome.Refused("The variant has no name")
        design.variantName(variant) != null -> Outcome.Refused("There is a variant $variant")
        else -> Outcome.Done(design.withVariant(variant, description))
    }
}

data class RemoveVariant(val variant: String) : Command<Board> {
    override val name get() = "Delete Variant"

    override fun applyTo(design: Board): Outcome<Board> =
        if (design.variantName(variant) == null) refusalOf(variant) else Outcome.Done(design.withoutVariant(variant))
}

data class RenameVariant(val variant: String, val to: String) : Command<Board> {
    override val name get() = "Rename Variant"

    override fun applyTo(design: Board): Outcome<Board> = when {
        design.variantName(variant) == null -> refusalOf(variant)
        to.isEmpty() -> Outcome.Refused("The variant has no name")
        else -> design.withRenamedVariant(variant, to)?.let(design::orSame) ?: Outcome.Refused("There is a variant $to")
    }
}

/** Says what a variant is for. */
data class DescribeVariant(val variant: String, val description: String) : Command<Board> {
    override val name get() = "Describe Variant"

    override fun applyTo(design: Board): Outcome<Board> =
        if (design.variantName(variant) == null) refusalOf(variant) else design.orSame(design.withVariant(variant, description))
}

private fun refusalOf(variant: String) = Outcome.Refused("There is no variant $variant")

/** Changes what holds for the whole board; null for what stays. */
data class ChangeSetup(
    val setup: BoardSetup? = null,
    val paper: Paper? = null,
    val titleBlock: TitleBlock? = null,
    val variables: Map<String, String>? = null,
) : Command<Board> {
    override val name get() = "Change Board Setup"

    override fun applyTo(design: Board): Outcome<Board> = design.orSame(
        design.copy(
            setup = setup ?: design.setup,
            paper = paper ?: design.paper,
            titleBlock = titleBlock ?: design.titleBlock,
            variables = variables ?: design.variables,
        ),
    )
}
