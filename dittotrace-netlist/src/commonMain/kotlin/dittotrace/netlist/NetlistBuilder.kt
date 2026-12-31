package dittotrace.netlist

import dittotrace.drawing.TitleBlock
import dittotrace.model.LibraryId
import dittotrace.model.StackedPins
import dittotrace.model.UuidPath
import dittotrace.model.compareNatural
import dittotrace.model.unescaped
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Group
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.RuleAreas
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextOwner
import dittotrace.schematic.Variant
import dittotrace.schematic.fixedFirst
import dittotrace.schematic.named

/** The path without the topmost sheet, as boards and netlists write it. */
val UuidPath.belowTop: UuidPath get() = UuidPath(steps.drop(1))

/**
 * The netlist of the design. One for a board has what the design is without a variant, and says what the variants change; what
 * the variant of this source leaves off the board is not in it.
 */
fun NetlistSource.netlist(use: NetlistUse): Netlist =
    NetlistBuilder(this, if (use == NetlistUse.BOARD && variant.isNotEmpty()) withVariant("") else this, use).build()

private class NetlistBuilder(private val chosen: NetlistSource, private val source: NetlistSource, private val use: NetlistUse) {
    private val symbols = source.symbols
    private val texts = source.texts
    private val schematic = symbols.schematic
    private val hierarchy = schematic.hierarchy
    private val variantNames = if (use == NetlistUse.BOARD) schematic.settings.variants.keys.sorted() else emptyList()

    /** The symbols and areas as each variant of the design has them. */
    private val variants: Map<String, Pair<PlacedSymbols, RuleAreas>> =
        variantNames.associateWith { source.withVariant(it).let { of -> of.symbols to of.areas } }

    fun build(): Netlist {
        val parts = chosen.parts(use)
        return Netlist(
            use = use,
            variables = schematic.settings.variables,
            sheets = hierarchy.places.mapIndexed(::sheet),
            parts = parts.map(::part),
            groups = if (use == NetlistUse.BOARD) hierarchy.places.flatMap(::groups) else emptyList(),
            variants = variantNames.associateWith { schematic.settings.variants[it].orEmpty() },
            libraryParts = parts.mapNotNull { symbols.drawn(it.symbol) }.distinctBy { it.id }.sortedBy { it.id }.map(::libraryPart),
            nets = nets(),
            chains = if (use == NetlistUse.BOARD) chains() else emptyList(),
        )
    }

    private fun sheet(index: Int, place: SheetPlace): SheetHead {
        val block = schematic.fileAt(place)?.titleBlock ?: TitleBlock.NONE
        val title = TitleBlock(
            texts.ofProject(block.title),
            texts.ofProject(block.date),
            texts.ofProject(block.revision),
            texts.ofProject(block.company),
            (1..TitleBlock.COMMENTS).map { texts.ofProject(block.comment(it)) },
        )
        return SheetHead(index + 1, texts.pathName(place), place.path.belowTop, place.file.orEmpty().substringAfterLast('/'), title)
    }

    private fun part(of: PartSymbols): NetlistPart {
        val it = of.symbol
        val library = checkNotNull(symbols.drawn(it))
        val units = if (library.unitCount > 1) {
            source.unitsOf(it).sortedWith(compareBy({ unit -> unit.unit }, { unit -> unit.symbol.id }))
        } else {
            listOf(it)
        }
        val owner = TextOwner.OfSymbol(it)
        val placed = if (it.symbol.localName == null) it.symbol.source else LibraryId("", it.symbol.localName.orEmpty())
        fun fixed(kind: FieldKind) = units.firstNotNullOfOrNull { unit -> source.text(unit, kind).ifEmpty { null } }.orEmpty()
        return NetlistPart(
            reference = source.reference(it),
            value = fixed(FieldKind.VALUE),
            footprint = fixed(FieldKind.FOOTPRINT),
            datasheet = fixed(FieldKind.DATASHEET),
            description = fixed(FieldKind.DESCRIPTION),
            fields = fields(units),
            source = placed,
            sourceDescription = texts.variable("SYMBOL_DESCRIPTION", owner).orEmpty(),
            properties = ownFields(it),
            sheetProperties = sheetFields(it.place),
            attributes = source.areas.attributes(it),
            variants = variants.mapNotNull { (name, seen) -> variant(it, name, seen.first, seen.second) },
            keywords = library.keywords,
            footprintFilters = library.footprintFilters,
            joinsPinsOfOneNumber = library.joinsPinsOfOneNumber,
            joinedPins = library.joinedPins,
            sheetName = texts.pathName(it.place),
            sheet = it.place.path.belowTop,
            classes = classes(it, library),
            id = it.symbol.id,
            otherIds = of.others.map { other -> other.symbol.id },
            units = units(of, library),
        )
    }

    private fun ownFields(it: PlacedSymbol) = it.symbol.fields.filter { field -> field.kind == FieldKind.USER && !field.isPrivate }
        .map { field -> NamedText(field.name, texts.shown(TextOwner.OfSymbol(it), field)) }

    /** Each field of any unit, with the text of the first unit that has one for it. */
    private fun fields(units: List<PlacedSymbol>): List<NamedText> {
        val found = LinkedHashMap<String, String>()
        for (unit in units) for ((name, text) in ownFields(unit)) if (found[name].isNullOrEmpty()) found[name] = text
        return found.map { (name, text) -> NamedText(name, text) }
    }

    private fun sheetFields(place: SheetPlace): List<NamedText> = place.sheet?.fields?.fixedFirst()?.map { field ->
        NamedText(field.kind.fixedName ?: field.name, texts.shown(place, field))
    } ?: listOf(
        NamedText(checkNotNull(FieldKind.SHEET_NAME.fixedName), place.name),
        NamedText(checkNotNull(FieldKind.SHEET_FILE.fixedName), place.top.file.substringAfterLast('/')),
    )

    private fun classes(it: PlacedSymbol, library: LibrarySymbol): List<String> {
        val units = if (library.unitCount > 1) source.unitsOf(it).filter { other -> other.unit != it.unit } + it else listOf(it)
        return units.flatMapTo(HashSet(), source.areas::classes).sorted()
    }

    private fun variant(it: PlacedSymbol, name: String, inVariant: PlacedSymbols, areas: RuleAreas): PartVariant? {
        val own = it.instance?.variants?.get(name)
        val owner = TextOwner.OfSymbol(it)
        val fields = otherFields(it, own, inVariant)
        val variant = PartVariant(
            name,
            areas.attributes(it),
            own?.symbol,
            fields.map { (field, text) -> NamedText(field, texts.shown(text, owner)) },
        )
        val isOther = variant.attributes != source.areas.attributes(it) || variant.symbol != null || variant.fields.isNotEmpty()
        return variant.takeIf { isOther }
    }

    /** The fields that are not as they are without the variant [own]. */
    private fun otherFields(it: PlacedSymbol, own: Variant?, inVariant: PlacedSymbols): Map<String, String> {
        val fields = LinkedHashMap<String, String>()
        for ((field, text) in own?.fields?.entries.orEmpty().sortedBy { entry -> entry.key }) {
            if (text != it.symbol.fields.named(field)?.let { base -> symbols.text(it, base) }.orEmpty()) fields[field] = text
        }
        if (own?.symbol == null) return fields
        for (field in it.symbol.fields) {
            val text = inVariant.text(it, field)
            if (field.name !in own.fields && text != symbols.text(it, field)) fields[field.kind.fixedName ?: field.name] = text
        }
        for (field in inVariant.substitute(it)?.fields.orEmpty()) {
            val isKnown = it.symbol.fields.named(field.name) != null || field.name in own.fields
            if (!isKnown && field.text.isNotEmpty()) fields[field.name] = field.text
        }
        return fields
    }

    /** All units that the symbol has in its library. A unit that is drawn from another symbol has the pins of that one. */
    private fun units(part: PartSymbols, library: LibrarySymbol): List<PartUnit> {
        val drawn = HashMap<Int, LibrarySymbol>()
        for (it in listOf(part.symbol) + part.others) symbols.drawn(it)?.let { own -> drawn.getOrPut(it.unit) { own } }
        return (1..library.unitCount.coerceAtLeast(1)).map { unit ->
            val own = drawn[unit]?.takeIf { unit <= it.unitCount } ?: library
            val pins = own.pins.filter { it.unit == 0 || it.unit == unit }.sortedWith(compareBy({ it.at.x }, { it.at.y }))
            val numbers = pins.flatMapTo(LinkedHashSet()) { StackedPins.parse(it.number).expanded() } - ""
            PartUnit(own.unitNames[unit] ?: PlacedSymbols.unitName(unit), numbers.toList())
        }
    }

    private fun groups(place: SheetPlace): List<NetlistGroup> {
        val file = schematic.fileAt(place) ?: return emptyList()
        val all = file.items.items
        val groups = all.filterIsInstance<Group>().ifEmpty { return emptyList() }
        val byId = all.associateBy { it.id }
        val path = place.path.belowTop
        val isShared = place.file?.let(hierarchy::showing).orEmpty().size > 1
        fun parts(member: SchematicItem?): List<UuidPath> = when (member) {
            is Symbol, is Group -> listOf(path + member.id)
            is Sheet -> hierarchy.places.filter { below -> below.upward.any { it.sheet?.id == member.id && it.parent === place } }
                .flatMap { below ->
                    schematic.fileAt(below)?.items?.items.orEmpty().filterIsInstance<Symbol>().map { below.path.belowTop + it.id }
                }
            else -> emptyList()
        }
        return groups.map { group ->
            val name = if (isShared) "${group.name} (${texts.pathName(place)})" else group.name
            NetlistGroup(name, path + group.id, group.source, group.members.flatMap { parts(byId[it]) })
        }
    }

    private fun libraryPart(symbol: LibrarySymbol): LibraryPart {
        fun text(kind: FieldKind) = symbol.field(kind)?.text.orEmpty()
        val pins = symbol.pinsByNumber().flatMap { pin ->
            StackedPins.parse(pin.number).expanded().map { LibraryPartPin(it, pin.name, pin.type) }
        }
        return LibraryPart(
            symbol.id,
            text(FieldKind.DESCRIPTION),
            text(FieldKind.DATASHEET),
            symbol.footprintFilters,
            symbol.fields.fixedFirst().map { NamedText(it.kind.fixedName ?: it.name, it.text) },
            pins,
        )
    }

    private fun nets(): List<NetlistNet> {
        val all = source.netPins(use).map { net ->
            Triple(
                if (use == NetlistUse.BOARD) net.name else unescaped(net.name),
                net,
                nodes(net),
            )
        }
        return all.filter { (_, _, nodes) -> nodes.isNotEmpty() }.sortedWith { a, b -> compareNatural(a.first, b.first) }
            .mapIndexed { index, (name, net, nodes) -> NetlistNet(index + 1, name, unescaped(source.classes[net.name].name), nodes) }
    }

    private fun nodes(net: NetPins): List<NetNode> {
        val first = net.pins.firstOrNull() ?: return emptyList()
        val isOneStack = net.pins.all {
            it.symbol == first.symbol && it.pin.library.at == first.pin.library.at && it.pin.name == first.pin.name
        }
        return net.pins.filter { !it.reference.startsWith("#") }.flatMap { on ->
            val pads = source.padsOf(on.symbol, on.pin.number)
            val symbol = if (use == NetlistUse.BOARD) on.symbol.run { place.path.belowTop + symbol.id } else null
            pads.map { pad ->
                val function = if (on.pin.name.isNotEmpty() || pads.size > 1) source.pinName(on.pin.name, pad) else ""
                NetNode(on.reference, pad, function, on.pin.type, isUnconnected = net.hasNoConnect && isOneStack, symbol)
            }
        }
    }

    private fun chains(): List<NetlistChain> = source.chains.upToDate.map { chain ->
        NetlistChain(chain, schematic.settings.netClasses.chainClasses[chain.name].orEmpty())
    }
}
