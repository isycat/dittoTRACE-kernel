package dittotrace.netlist.files

import dittotrace.drawing.TitleBlock
import dittotrace.model.LibraryId
import dittotrace.model.UuidPath
import dittotrace.model.unescaped
import dittotrace.netlist.LibraryPart
import dittotrace.netlist.NamedText
import dittotrace.netlist.Netlist
import dittotrace.netlist.NetlistChain
import dittotrace.netlist.NetlistGroup
import dittotrace.netlist.NetlistNet
import dittotrace.netlist.NetlistPart
import dittotrace.netlist.NetlistUse
import dittotrace.netlist.PartVariant
import dittotrace.schematic.Attributes
import dittotrace.schematic.NetChain
import dittotrace.schematic.PinType
import dittotrace.syntax.ByteSink
import dittotrace.syntax.SyntaxWriter

/** Where a netlist comes from: the file of its schematic, the time it is made as `2026-12-24T12:15:13`, and the program. */
data class NetlistOrigin(val file: String, val time: String, val program: String)

/** The netlist as KiCad's board editor reads it. [addressOf] knows where a library of symbols is. */
fun Netlist.toKicad(origin: NetlistOrigin, addressOf: (library: String) -> String? = { null }): ByteArray {
    val bytes = ByteSink()
    KicadNetlistWriter(SyntaxSink(SyntaxWriter(sink = bytes)), addressOf).write(this, origin)
    bytes.byte('\n'.code)
    return bytes.toByteArray()
}

/** The netlist as the XML that programs for lists of parts read. */
fun Netlist.toXml(origin: NetlistOrigin, addressOf: (library: String) -> String? = { null }): String =
    XmlSink().also { KicadNetlistWriter(it, addressOf, idSeparator = " ").write(this, origin) }.toString()

private val PinType.word: String get() = when (this) {
    PinType.POWER_INPUT -> "power_in"
    PinType.POWER_OUTPUT -> "power_out"
    else -> name.lowercase()
}

private class KicadNetlistWriter(
    private val sink: NetlistSink,
    private val addressOf: (library: String) -> String?,
    private val idSeparator: String = "",
) {
    /** A path as KiCad writes that of a sheet, with a slash at both ends. */
    private val UuidPath.ofSheet get() = "$this/"

    fun write(netlist: Netlist, origin: NetlistOrigin) = sink.element("export", "version" to "E") {
        head(netlist, origin)
        sink.element("components") { netlist.parts.forEach(::part) }
        if (netlist.use == NetlistUse.BOARD) {
            sink.element("groups") { netlist.groups.forEach(::group) }
            sink.element("variants") {
                for ((name, description) in netlist.variants) {
                    if (description.isEmpty()) {
                        sink.element("variant", "name" to name)
                    } else {
                        sink.element("variant", "name" to name, "description" to description)
                    }
                }
            }
        }
        sink.element("libparts") { netlist.libraryParts.forEach(::libraryPart) }
        libraries(netlist)
        sink.element("nets") { netlist.nets.forEach(::net) }
        if (netlist.chains.isNotEmpty()) sink.element("net_chains") { netlist.chains.forEach(::chain) }
    }

    private fun head(netlist: Netlist, origin: NetlistOrigin) = sink.element("design") {
        sink.element("source", origin.file)
        sink.element("date", origin.time)
        sink.element("tool", origin.program)
        for ((name, text) in netlist.variables.entries.sortedBy { it.key }) sink.element("textvar", text, "name" to name)
        for (sheet in netlist.sheets) {
            sink.element("sheet", "number" to "${sheet.number}", "name" to sheet.name, "tstamps" to sheet.path.ofSheet) {
                sink.element("title_block") {
                    sink.element("title", sheet.title.title)
                    sink.element("company", sheet.title.company)
                    sink.element("rev", sheet.title.revision)
                    sink.element("date", sheet.title.date)
                    sink.element("source", sheet.file)
                    for (i in 1..TitleBlock.COMMENTS) sink.element("comment", "number" to "$i", "value" to sheet.title.comment(i))
                }
            }
        }
    }

    private fun property(name: String, value: String) = sink.element("property", "name" to name, "value" to value)

    private fun fields(fields: List<NamedText>) = sink.element("fields") {
        for ((name, text) in fields) sink.element("field", unescaped(text), "name" to unescaped(name))
    }

    private fun part(part: NetlistPart) = sink.element("comp", "ref" to part.reference) {
        sink.element("value", unescaped(part.value).ifEmpty { "~" })
        val fixed = listOf("Footprint" to part.footprint, "Datasheet" to part.datasheet, "Description" to part.description)
        for ((name, text) in fixed) if (text.isNotEmpty()) sink.element(name.lowercase(), unescaped(text))
        fields(part.fields + fixed.map { (name, text) -> NamedText(name, text) })
        val source = part.source
        sink.element("libsource", "lib" to source.library, "part" to source.name, "description" to part.sourceDescription)
        properties(part)
        sink.element("sheetpath", "names" to part.sheetName, "tstamps" to part.sheet.ofSheet)
        if (part.classes.isNotEmpty()) {
            sink.element("component_classes") { part.classes.forEach { sink.element("class", unescaped(it)) } }
        }
        sink.element("tstamps") {
            for (id in part.otherIds) sink.text("$id$idSeparator")
            sink.text(part.id.toString())
        }
        sink.element("units") {
            for (unit in part.units) {
                sink.element("unit", "name" to unit.name) {
                    sink.element("pins") { unit.pins.forEach { sink.element("pin", "num" to it) } }
                }
            }
        }
    }

    private fun properties(part: NetlistPart) {
        for ((name, text) in part.properties + part.sheetProperties) property(name, text)
        for ((name, isSet) in ATTRIBUTES) if (isSet(part.attributes)) sink.element("property", "name" to name)
        if (part.variants.isNotEmpty()) sink.element("variants") { part.variants.forEach { variant(it, part.attributes) } }
        if (part.keywords.isNotEmpty()) property("ki_keywords", part.keywords)
        if (part.footprintFilters.isNotEmpty()) property("ki_fp_filters", part.footprintFilters.joinToString(" "))
        if (part.joinsPinsOfOneNumber) sink.element("duplicate_pin_numbers_are_jumpers", "1")
        if (part.joinedPins.isNotEmpty()) {
            sink.element("jumper_pin_groups") {
                for (group in part.joinedPins) sink.element("group") { group.forEach { sink.element("pin", it) } }
            }
        }
    }

    private fun variant(variant: PartVariant, base: Attributes) = sink.element("variant", "name" to variant.name) {
        for ((name, isSet) in ATTRIBUTES_OF_VARIANTS) {
            if (isSet(variant.attributes) != isSet(base)) property(name, if (isSet(base)) "0" else "1")
        }
        variant.symbol?.let { property("symbol_override", it.toString()) }
        if (variant.fields.isNotEmpty()) fields(variant.fields)
    }

    private fun group(group: NetlistGroup) = sink.element(
        "group",
        "name" to group.name,
        "uuid" to group.id.toString(),
        "lib_id" to (group.source ?: LibraryId.NONE).toString(),
    ) {
        sink.element("members") { for (member in group.members) sink.element("member", "uuid" to member.toString()) }
    }

    private fun libraryPart(part: LibraryPart) = sink.element("libpart", "lib" to part.id.library, "part" to part.id.name) {
        if (part.description.isNotEmpty()) sink.element("description", part.description)
        if (part.datasheet.isNotEmpty()) sink.element("docs", part.datasheet)
        if (part.footprintFilters.isNotEmpty()) {
            sink.element("footprints") { for (filter in part.footprintFilters) if (filter.isNotEmpty()) sink.element("fp", filter) }
        }
        sink.element("fields") { for ((name, text) in part.fields) sink.element("field", text, "name" to name) }
        if (part.pins.isNotEmpty()) {
            sink.element("pins") {
                for (pin in part.pins) sink.element("pin", "num" to pin.number, "name" to pin.name, "type" to pin.type.word)
            }
        }
    }

    private fun libraries(netlist: Netlist) = sink.element("libraries") {
        for (name in netlist.libraryParts.mapTo(HashSet()) { it.id.library }.sorted()) {
            val address = if (name.isEmpty()) null else addressOf(name)
            if (address != null) sink.element("library", "logical" to name) { sink.element("uri", address) }
        }
    }

    private fun net(net: NetlistNet) = sink.element("net", "code" to "${net.code}", "name" to net.name, "class" to net.netClass) {
        for (node in net.nodes) {
            sink.open("node")
            sink.attribute("ref", node.reference)
            sink.attribute("pin", node.pad)
            if (node.function.isNotEmpty()) sink.attribute("pinfunction", node.function)
            sink.attribute("pintype", node.type.word + if (node.isUnconnected) "+no_connect" else "")
            sink.close()
        }
    }

    private fun chain(of: NetlistChain) = sink.element("net_chain") {
        val chain = of.chain
        sink.attribute("name", chain.name)
        if (chain.netClass.isNotEmpty()) sink.attribute("net_class", chain.netClass)
        if (of.chainClass.isNotEmpty()) sink.attribute("net_chain_class", of.chainClass)
        if (!chain.color.isUnspecified) sink.attribute("color", chain.color.toHex())
        sink.element("members") { for (net in chain.nets.sorted()) sink.element("member", "net" to net) }
        val ends: List<NetChain.End> = listOfNotNull(chain.from, chain.to)
        if (ends.isNotEmpty()) {
            sink.element("terminal_pins") {
                for (end in ends) sink.element("terminal_pin", "ref" to end.reference, "pin" to end.number)
            }
        }
    }

    private companion object {
        val ATTRIBUTES: List<Pair<String, (Attributes) -> Boolean>> = listOf(
            "exclude_from_bom" to Attributes::isExcludedFromParts,
            "exclude_from_sim" to Attributes::isExcludedFromSimulation,
            "exclude_from_board" to Attributes::isExcludedFromBoard,
            "exclude_from_pos_files" to Attributes::isExcludedFromPositions,
            "dnp" to Attributes::isNotFitted,
        )
        val ATTRIBUTES_OF_VARIANTS = listOf(ATTRIBUTES[4], ATTRIBUTES[0], ATTRIBUTES[1], ATTRIBUTES[3])
    }
}
