package dittotrace.netlist.files

import dittotrace.drawing.Color
import dittotrace.drawing.TitleBlock
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.netlist.LibraryPart
import dittotrace.netlist.LibraryPartPin
import dittotrace.netlist.NamedText
import dittotrace.netlist.NetNode
import dittotrace.netlist.Netlist
import dittotrace.netlist.NetlistChain
import dittotrace.netlist.NetlistGroup
import dittotrace.netlist.NetlistNet
import dittotrace.netlist.NetlistPart
import dittotrace.netlist.NetlistUse
import dittotrace.netlist.PartUnit
import dittotrace.netlist.PartVariant
import dittotrace.netlist.SheetHead
import dittotrace.schematic.Attributes
import dittotrace.schematic.NetChain
import dittotrace.schematic.PinType
import dittotrace.syntax.Keywords
import dittotrace.syntax.SyntaxError
import dittotrace.syntax.SyntaxReader
import dittotrace.syntax.Token

/** Reads a netlist that [toKicad] or KiCad wrote for a board, or stops with a [SyntaxError]. */
fun readKicadNetlist(file: ByteArray): Netlist {
    val syntax = SyntaxReader(file, Keywords(emptyList()), hasBars = false)
    if (syntax.next() != Token.OPEN) syntax.fail("this is no netlist")
    return NetlistMaker(Entry.read(syntax)).netlist()
}

/** A list of a netlist file: its name, the texts in it, and the lists in it. */
private class Entry(val name: String, val texts: List<String>, val entries: List<Entry>) {
    val text: String get() = texts.firstOrNull().orEmpty()

    fun find(name: String): Entry? = entries.find { it.name == name }

    /** The text of the entry [name], and nothing where there is none. */
    operator fun get(name: String): String = find(name)?.text.orEmpty()

    fun all(name: String): List<Entry> = entries.filter { it.name == name }

    /** The entries called [name] in the list called [list]. */
    fun all(list: String, name: String): List<Entry> = find(list)?.all(name).orEmpty()

    companion object {
        /** Reads the list whose bracket was just opened. */
        fun read(syntax: SyntaxReader): Entry {
            syntax.next()
            val name = syntax.text()
            val texts = ArrayList<String>()
            val entries = ArrayList<Entry>()
            while (true) {
                when (syntax.next()) {
                    Token.OPEN -> entries += read(syntax)
                    Token.CLOSE -> return Entry(name, texts, entries)
                    Token.END -> syntax.fail("the netlist stops too early")
                    else -> texts += syntax.text()
                }
            }
        }
    }
}

private class NetlistMaker(private val file: Entry) {
    private val design = file.find("design")
    private val libraryParts = file.all("libparts", "libpart").map(::libraryPart)
    private val filters = libraryParts.associate { it.id to it.footprintFilters }

    fun netlist() = Netlist(
        use = NetlistUse.BOARD,
        variables = design?.all("textvar").orEmpty().associate { it["name"] to it.text },
        sheets = design?.all("sheet").orEmpty().map(::sheet),
        parts = file.all("components", "comp").map(::part),
        groups = file.all("groups", "group").map { group ->
            val members = group.all("members", "member").map { UuidPath.parse(it["uuid"]) }
            NetlistGroup(group["name"], UuidPath.parse(group["uuid"]), id(group["lib_id"]), members)
        },
        variants = file.all("variants", "variant").associate { it["name"] to it["description"] },
        libraryParts = libraryParts,
        nets = file.all("nets", "net").map(::net),
        chains = file.all("net_chains", "net_chain").map(::chain),
    )

    private fun id(text: String): LibraryId? = if (text.isEmpty()) null else LibraryId.parse(text)

    private fun sheet(entry: Entry): SheetHead {
        val title = entry.find("title_block") ?: Entry("", emptyList(), emptyList())
        val comments = title.all("comment").associate { it["number"].toIntOrNull() to it["value"] }
        val block = TitleBlock(
            title = title["title"],
            date = title["date"],
            revision = title["rev"],
            company = title["company"],
            comments = (1..TitleBlock.COMMENTS).map { comments[it].orEmpty() },
        )
        return SheetHead(entry["number"].toIntOrNull() ?: 0, entry["name"], UuidPath.parse(entry["tstamps"]), title["source"], block)
    }

    private fun texts(entries: List<Entry>): List<NamedText> = entries.map { NamedText(it["name"], it.text) }

    private fun part(entry: Entry): NetlistPart {
        val fields = texts(entry.all("fields", "field"))
        fun fixed(name: String) = entry[name.lowercase()].ifEmpty { fields.find { it.name == name }?.text.orEmpty() }
        val attributes = entry.all("property").filter { it.find("value") == null }.mapTo(HashSet()) { it["name"] }
        val properties = entry.all("property").filter { it.find("value") != null }.map { NamedText(it["name"], it["value"]) }
        val (ofSheet, own) = properties.filter { it.name !in KEYWORDS_AND_FILTERS }.partition { it.name in SHEET_PROPERTIES }
        fun property(name: String) = properties.find { it.name == name }?.text.orEmpty()
        val source = entry.find("libsource")
        val sourceId = LibraryId(source?.get("lib").orEmpty(), source?.get("part").orEmpty())
        val ids = entry.find("tstamps")?.texts.orEmpty().mapNotNull(Uuid::parse)
        val ownAttributes = Attributes(
            isExcludedFromSimulation = "exclude_from_sim" in attributes,
            isExcludedFromParts = "exclude_from_bom" in attributes,
            isExcludedFromBoard = "exclude_from_board" in attributes,
            isExcludedFromPositions = "exclude_from_pos_files" in attributes,
            isNotFitted = "dnp" in attributes,
        )
        return NetlistPart(
            reference = entry["ref"],
            value = entry["value"],
            footprint = fixed("Footprint"),
            datasheet = fixed("Datasheet"),
            description = fixed("Description"),
            fields = fields.filter { it.name !in FIXED_FIELDS },
            source = sourceId,
            sourceDescription = source?.get("description").orEmpty(),
            properties = own,
            sheetProperties = ofSheet,
            attributes = ownAttributes,
            variants = entry.all("variants", "variant").map { variant(it, ownAttributes) },
            keywords = property("ki_keywords"),
            footprintFilters = filters[sourceId] ?: property("ki_fp_filters").split(' ').filter { it.isNotEmpty() },
            joinsPinsOfOneNumber = entry["duplicate_pin_numbers_are_jumpers"] == "1",
            joinedPins = entry.all("jumper_pin_groups", "group").map { group -> group.all("pin").mapTo(LinkedHashSet()) { it.text } },
            sheetName = entry.find("sheetpath")?.get("names").orEmpty(),
            sheet = UuidPath.parse(entry.find("sheetpath")?.get("tstamps").orEmpty()),
            classes = entry.all("component_classes", "class").map { it.text },
            id = ids.lastOrNull() ?: Uuid(0, 0),
            otherIds = ids.dropLast(1),
            units = entry.all("units", "unit").map { unit -> PartUnit(unit["name"], unit.all("pins", "pin").map { it["num"] }) },
        )
    }

    private fun variant(entry: Entry, base: Attributes): PartVariant {
        val properties = entry.all("property").associate { it["name"].lowercase() to (it.find("value")?.text ?: "1") }
        fun flag(name: String, own: Boolean) = properties[name]?.let { it.isNotEmpty() && it != "0" && it.lowercase() != "false" } ?: own
        return PartVariant(
            name = entry["name"],
            attributes = base.copy(
                isNotFitted = flag("dnp", base.isNotFitted),
                isExcludedFromParts = flag("exclude_from_bom", base.isExcludedFromParts),
                isExcludedFromSimulation = flag("exclude_from_sim", base.isExcludedFromSimulation),
                isExcludedFromPositions = flag("exclude_from_pos_files", base.isExcludedFromPositions),
            ),
            symbol = properties["symbol_override"]?.let(::id),
            fields = entry.all("fields", "field").map { NamedText(it["name"], it.find("value")?.text ?: it.text) },
        )
    }

    private fun libraryPart(entry: Entry) = LibraryPart(
        id = LibraryId(entry["lib"], entry["part"]),
        description = entry["description"],
        datasheet = entry["docs"],
        footprintFilters = entry.all("footprints", "fp").map { it.text },
        fields = texts(entry.all("fields", "field")),
        pins = entry.all("pins", "pin").map { LibraryPartPin(it["num"], it["name"], pinType(it["type"])) },
    )

    private fun pinType(word: String): PinType = when (word) {
        "power_in" -> PinType.POWER_INPUT
        "power_out" -> PinType.POWER_OUTPUT
        else -> PinType.entries.find { it.name.equals(word, ignoreCase = true) } ?: PinType.UNSPECIFIED
    }

    private fun net(entry: Entry): NetlistNet {
        val nodes = entry.all("node").map { node ->
            val type = node["pintype"]
            NetNode(node["ref"], node["pin"], node["pinfunction"], pinType(type.substringBefore('+')), type.endsWith("+no_connect"))
        }
        val code = entry["code"]
        return NetlistNet(code.toIntOrNull() ?: 0, entry["name"].ifEmpty { "N-00000$code" }, entry["class"], nodes)
    }

    private fun chain(entry: Entry): NetlistChain {
        val ends = entry.all("terminal_pins", "terminal_pin").map { NetChain.End(it["ref"], it["pin"]) }
        val chain = NetChain(
            name = entry["name"],
            from = ends.getOrNull(0),
            to = ends.getOrNull(1),
            netClass = entry["net_class"],
            color = Color.parse(entry["color"]) ?: Color.UNSPECIFIED,
            nets = entry.all("members", "member").mapTo(LinkedHashSet()) { it["net"] },
        )
        return NetlistChain(chain, entry["net_chain_class"])
    }

    private companion object {
        val FIXED_FIELDS = setOf("Footprint", "Datasheet", "Description")
        val KEYWORDS_AND_FILTERS = setOf("ki_keywords", "ki_fp_filters")
        val SHEET_PROPERTIES = setOf("Sheetname", "Sheetfile")
    }
}
