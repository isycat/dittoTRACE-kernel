package dittotrace.schematic.files

import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.flag
import dittotrace.files.lists
import dittotrace.files.onlyFlag
import dittotrace.files.onlyText
import dittotrace.files.text
import dittotrace.files.unexpected
import dittotrace.model.LibraryId
import dittotrace.model.UuidPath
import dittotrace.schematic.Attributes
import dittotrace.schematic.PinMapChoice
import dittotrace.schematic.Variant
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.list

/** Reads the lists of an item's places in each project. [read] takes the rest of the list that starts with a path. */
internal inline fun KicadReader.instances(read: (project: String, path: UuidPath) -> Unit) = lists { list ->
    if (list != Word.PROJECT) unexpected()
    val project = text()
    lists { if (it == Word.PATH) read(project, UuidPath.parse(text())) else unexpected() }
}

/** Reads the part of an attribute's list after its name; null where [word] is not one. */
internal fun KicadReader.attribute(word: Word, attributes: Attributes): Attributes? = when (word) {
    Word.EXCLUDE_FROM_SIM -> attributes.copy(isExcludedFromSimulation = onlyFlag())
    Word.IN_BOM -> attributes.copy(isExcludedFromParts = !onlyFlag())
    Word.ON_BOARD -> attributes.copy(isExcludedFromBoard = !onlyFlag())
    Word.IN_POS_FILES -> attributes.copy(isExcludedFromPositions = !onlyFlag())
    Word.DNP -> attributes.copy(isNotFitted = onlyFlag())
    else -> null
}

/** Reads a variant of an item that itself has the attributes [own], into [variants]. Older files said `in_bom` the wrong way round. */
internal fun KicadReader.variant(own: Attributes, variants: MutableMap<String, Variant>, isInverted: Boolean) {
    var name = ""
    var attributes = own
    val fields = linkedMapOf<String, String>()
    var symbol: LibraryId? = null
    var pinMap = PinMapChoice.DEFAULT
    lists {
        when (it) {
            Word.NAME -> name = onlyText()
            Word.FIELD -> variantField(fields)
            Word.PIN_MAP_OVERRIDE -> pinMap = pinMapChoice()
            Word.SYMBOL_OVERRIDE -> symbol = LibraryId.parse(onlyText().replace("{slash}", "/"))
            else -> {
                attributes = attribute(it, attributes) ?: unexpected()
                if (it == Word.IN_BOM && isInverted) attributes = attributes.copy(isExcludedFromParts = !attributes.isExcludedFromParts)
            }
        }
    }
    if (name.isNotEmpty()) variants[name] = Variant(attributes, fields, symbol, pinMap)
}

private fun KicadReader.variantField(fields: MutableMap<String, String>) {
    var name = ""
    var value = ""
    lists {
        when (it) {
            Word.NAME -> name = onlyText()
            Word.VALUE -> value = onlyText()
            else -> unexpected()
        }
    }
    fields[name] = value
}

/** Writes instances in a list for each project, which is the one that the first step of their paths names, and in their order there. */
internal inline fun <T> SyntaxWriter.instances(
    instances: List<T>,
    crossinline path: (T) -> UuidPath,
    project: (T) -> String,
    write: (T) -> Unit,
) {
    val groups = instances.filter { path(it).steps.isNotEmpty() }.groupBy { path(it).steps.first() }
    if (groups.isEmpty()) return
    list("instances") {
        for (group in groups.values) {
            list("project") {
                string(project(group.first()))
                for (instance in group) {
                    list("path") {
                        string(path(instance).toString())
                        write(instance)
                    }
                }
            }
        }
    }
}

/** Writes the variants that differ from the item itself, which has the attributes [own], by name. */
internal fun SyntaxWriter.variants(variants: Map<String, Variant>, own: Attributes) {
    for ((name, variant) in variants.entries.sortedBy { it.key }) {
        if (!variant.differsFrom(own)) continue
        val it = variant.attributes
        list("variant") {
            text("name", name)
            if (it.isNotFitted != own.isNotFitted) flag("dnp", it.isNotFitted)
            if (it.isExcludedFromSimulation != own.isExcludedFromSimulation) flag("exclude_from_sim", it.isExcludedFromSimulation)
            if (it.isExcludedFromParts != own.isExcludedFromParts) flag("in_bom", !it.isExcludedFromParts)
            if (it.isExcludedFromBoard != own.isExcludedFromBoard) flag("on_board", !it.isExcludedFromBoard)
            if (it.isExcludedFromPositions != own.isExcludedFromPositions) flag("in_pos_files", !it.isExcludedFromPositions)
            for ((field, value) in variant.fields.entries.sortedBy { it.key }) {
                list("field") {
                    text("name", field)
                    text("value", value)
                }
            }
            variant.symbol?.let { text("symbol_override", it.toString()) }
            pinMapChoice(variant.pinMap)
        }
    }
}
