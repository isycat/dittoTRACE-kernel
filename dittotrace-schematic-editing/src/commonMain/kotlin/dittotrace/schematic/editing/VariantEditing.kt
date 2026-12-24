package dittotrace.schematic.editing

import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.AreaInstance
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.RuleArea
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import dittotrace.schematic.Variant
import dittotrace.schematic.mapItems
import dittotrace.schematic.mismatchesWith
import dittotrace.schematic.named

/** Adds a variant of the design, which is like the design itself, or like the variant [like]. */
data class AddVariant(val variant: String, val description: String = "", val like: String? = null) : Command<Schematic> {
    override val name get() = "Add Variant"

    override fun applyTo(design: Schematic): Outcome<Schematic> = when {
        variant.isEmpty() -> Outcome.Refused("The variant has no name")
        variant in design.settings.variants -> Outcome.Refused("There is a variant $variant")
        like == null -> Outcome.Done(design.withVariants { it + (variant to description) })
        like !in design.settings.variants -> Outcome.Refused("There is no variant $like")
        else -> Outcome.Done(
            design.withVariants { it + (variant to description.ifEmpty { it.getValue(like) }) }
                .mapVariants { all -> all[like]?.let { all + (variant to it) } ?: all },
        )
    }
}

data class RemoveVariant(val variant: String) : Command<Schematic> {
    override val name get() = "Delete Variant"

    override fun applyTo(design: Schematic): Outcome<Schematic> = if (variant !in design.settings.variants) {
        Outcome.Refused("There is no variant $variant")
    } else {
        Outcome.Done(design.withVariants { it - variant }.mapVariants { it - variant })
    }
}

data class RenameVariant(val variant: String, val to: String) : Command<Schematic> {
    override val name get() = "Rename Variant"

    override fun applyTo(design: Schematic): Outcome<Schematic> = when {
        variant !in design.settings.variants -> Outcome.Refused("There is no variant $variant")
        to.isEmpty() -> Outcome.Refused("The variant has no name")
        to == variant -> Outcome.Done(design)
        to in design.settings.variants -> Outcome.Refused("There is a variant $to")
        else -> Outcome.Done(design.withVariants(::renamed).mapVariants(::renamed))
    }

    private fun <T> renamed(all: Map<String, T>): Map<String, T> =
        if (variant in all) all.entries.associate { (name, value) -> (if (name == variant) to else name) to value } else all
}

/** Says what a variant is for. */
data class DescribeVariant(val variant: String, val description: String) : Command<Schematic> {
    override val name get() = "Describe Variant"

    override fun applyTo(design: Schematic): Outcome<Schematic> = if (variant !in design.settings.variants) {
        Outcome.Refused("There is no variant $variant")
    } else {
        Outcome.Done(design.withVariants { it + (variant to description) })
    }
}

private fun Schematic.withVariants(change: (Map<String, String>) -> Map<String, String>) =
    withSettings(settings.copy(variants = change(settings.variants)))

private fun Schematic.mapVariants(change: (Map<String, Variant>) -> Map<String, Variant>): Schematic {
    val changed = files.mapValues { (_, file) ->
        val left = HashSet<String>()
        val mapped = file.mapItems { item ->
            val new = item.mapVariants(change)
            if (new == item) return@mapItems item
            left += item.usedSymbols - new.usedSymbols
            new
        }
        if (left.isEmpty()) mapped else mapped.withoutUnused(left)
    }.filter { (path, file) -> file !== files[path] }
    return if (changed.isEmpty()) this else withFiles(files + changed)
}

private fun SchematicItem.mapVariants(change: (Map<String, Variant>) -> Map<String, Variant>): SchematicItem = when (this) {
    is Symbol -> copy(instances = instances.map { it.copy(variants = change(it.variants)) })
    is Sheet -> copy(instances = instances.map { it.copy(variants = change(it.variants)) })
    is RuleArea -> copy(instances = instances.map { it.copy(variants = change(it.variants)) })
    else -> this
}

/** What the symbol is in [variant] on the sheet at [place]: what it is itself where nothing else is said. */
fun Symbol.variant(place: UuidPath, variant: String): Variant = instance(place)?.variants?.get(variant) ?: unvaried

private val Symbol.unvaried get() = Variant(attributes, pinMap = pinMap)

/** This with [content] in [variant] on the sheet at [place]. What is as in the design itself is not kept. */
fun Symbol.withVariant(place: UuidPath, variant: String, content: Variant): Symbol {
    val kept = content.takeIf { it != unvaried }
    return copy(instances = instances.map { if (it.path == place) it.copy(variants = it.variants.with(variant, kept)) else it })
}

fun Sheet.withVariant(place: UuidPath, variant: String, content: Variant): Sheet {
    val kept = content.copy(fields = content.fields.filter { (name, text) -> fields.named(name)?.text != text })
        .takeIf { it.differsFrom(attributes) }
    return copy(instances = instances.map { if (it.path == place) it.copy(variants = it.variants.with(variant, kept)) else it })
}

fun RuleArea.withVariant(place: UuidPath, project: String, variant: String, content: Variant): RuleArea {
    val kept = content.takeIf { it.differsFrom(attributes) }
    val own = instances.find { it.path == place } ?: AreaInstance(place, project, emptyMap())
    val changed = own.copy(variants = own.variants.with(variant, kept))
    return copy(instances = instances.filter { it.path != place } + listOf(changed).filter { it.variants.isNotEmpty() })
}

private fun Map<String, Variant>.with(name: String, content: Variant?) = if (content == null) this - name else this + (name to content)

/**
 * Makes the symbol, sheet or area with the handle [item] be as [content] says in [variant], where the sheet at [place] shows it.
 * [library] is the symbol that takes the place of the drawn one there, for a content that names one.
 */
data class ChangeVariant(
    override val path: String,
    val item: Int,
    val place: UuidPath,
    val variant: String,
    val content: Variant,
    override val seed: Uuid,
    val library: LibrarySymbol? = null,
) : SheetCommand {
    override val name get() = "Change Variant"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        if (variant !in schematic.settings.variants) return Outcome.Refused("There is no variant $variant")
        if (schematic.hierarchy.showing(path).none { it.path == place }) return Outcome.Refused("The sheet is not at that place")
        draft[item] = when (val own = draft.find(item)) {
            is Symbol -> {
                refusal(draft, own)?.let { return it }
                own.withVariant(place, variant, content.copy(fields = varied(draft, own)))
            }
            is Sheet -> own.withVariant(place, variant, content)
            is RuleArea -> own.withVariant(place, schematic.settings.project, variant, content)
            else -> return Outcome.Refused("Only symbols, sheets and areas differ in variants", listOf(item))
        }
        return null
    }

    private fun refusal(draft: SheetDraft, own: Symbol): Outcome.Refused? {
        val id = content.symbol?.takeIf { it != own.source } ?: return null
        val other = library?.copy(id = id) ?: draft.file.symbols["$id"] ?: return Outcome.Refused("There is no symbol $id", listOf(item))
        val drawn = draft.file.librarySymbol(own)
        if (drawn != null && drawn.mismatchesWith(other).isNotEmpty()) {
            return Outcome.Refused("The pins of $id are not where those of the drawn symbol are", listOf(item))
        }
        return if (draft.keep(other) == "$id") null else Outcome.Refused("The sheet has another symbol called $id", listOf(item))
    }

    /** The texts of the content that differ from what the symbol, or the one in its place, has without them. */
    private fun varied(draft: SheetDraft, own: Symbol): Map<String, String> {
        val other = content.symbol?.let { draft.file.symbols["$it"] }?.takeIf { content.symbol != own.source }
        return content.fields.filter { (name, text) ->
            text != (other?.fields?.named(name)?.text?.ifEmpty { null } ?: own.fields.named(name)?.text)
        }
    }
}
