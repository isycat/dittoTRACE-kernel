package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.model.withoutNumber
import dittotrace.schematic.AreaInstance
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Group
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.RuleArea
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.SheetInstance
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.find
import dittotrace.schematic.mapItems
import dittotrace.schematic.moved
import dittotrace.schematic.renamed
import kotlin.random.Random

/**
 * What was copied of the sheet at [from] in the file at [path]: its [items], the [symbols] of libraries they use, and the
 * [files] by their paths that the sheets among them show, and those that these show.
 */
data class Fragment(
    val items: List<SchematicItem>,
    val symbols: Map<String, LibrarySymbol> = emptyMap(),
    val files: Map<String, SheetFile> = emptyMap(),
    val from: UuidPath = UuidPath(),
    val path: String = "",
)

/** The items of [handles] at [place] with all they need elsewhere. */
fun Schematic.copied(place: SheetPlace, handles: Set<Int>): Fragment {
    val file = fileAt(place) ?: return Fragment(emptyList())
    val items = SheetDraft(file, Uuid.NIL).withMembers(handles).sorted().map { file.items[it] }
    val names = items.filterIsInstance<Symbol>().flatMapTo(HashSet()) { symbol ->
        symbol.instances.flatMap { it.variants.values }.mapNotNull { it.symbol?.toString() } + symbol.libraryName
    }
    val paths = items.filterIsInstance<Sheet>().map { place.path + it.id }
    val files = hierarchy.places.filter { below -> paths.any { below.path.startsWith(it) } }.mapNotNull { it.file }.distinct()
    return Fragment(
        items,
        file.symbols.filterKeys(names::contains),
        files.associateWith(this.files::getValue),
        place.path,
        place.file.orEmpty(),
    )
}

/** What becomes of the numbers of pasted symbols. */
enum class PastedNumbers {
    /** They stay, also where others have them. */
    KEEP,

    /** Those that others have become new ones. */
    UNIQUE,

    /** They go. */
    REMOVE,
}

/** Puts a copy of what is in [fragment] on the sheet in the file at [path], moved by [by]. */
data class PasteItems(
    val path: String,
    val fragment: Fragment,
    val by: Point,
    val seed: Uuid,
    val numbers: PastedNumbers = PastedNumbers.UNIQUE,

    /** Whether what is not in the design any more is still itself, as after a cut, so that boards know its parts again. */
    val keepsLost: Boolean = false,
) : Command<Schematic> {
    override val name get() = "Paste"

    override fun applyTo(design: Schematic): Outcome<Schematic> {
        val file = design.files[path] ?: return Outcome.Refused("There is no sheet $path")
        return Paster(design, path, file, this).pasted()
    }

    internal val random: Random get() = Random(seed.high xor seed.low)

    /** The ids that the items of [fragment] get, by those they have. They are the first to be taken from [random]. */
    internal fun newIds(random: Random = this.random): Map<Uuid, Uuid> = fragment.items.associate { it.id to Uuid.random(random) }
}

/** This with a copy of [symbol], and the name that it goes by: that of the library, or one with a number where another has that. */
internal fun SheetFile.keeping(symbol: LibrarySymbol, name: String = symbol.id.toString()): Pair<SheetFile, String> {
    val names = generateSequence(1) { it + 1 }.map { "${symbol.name}_$it" }
    val free = (sequenceOf(name) + names).first { symbols[it].let { own -> own == null || own == symbol } }
    return (if (free in symbols) this else copy(symbols = symbols + (free to symbol))) to free
}

/** The first name that is not among [taken]: [name], or it with the next number after its own. */
fun freeName(name: String, taken: Set<String>): String {
    if (taken.none { it.equals(name, ignoreCase = true) }) return name
    val stem = name.trimEnd { it in '0'..'9' }
    val number = name.substring(stem.length).toLongOrNull() ?: 0
    return generateSequence(number + 1) { it + 1 }.map { stem + it }.first { free -> taken.none { it.equals(free, ignoreCase = true) } }
}

private class Paster(private val before: Schematic, private val path: String, file: SheetFile, private val command: PasteItems) {
    private val fragment = command.fragment
    private val random = command.random
    private val places = before.hierarchy.showing(path)
    private val project = before.settings.project
    private val settings = before.settings
    private var target = file
    private val files = LinkedHashMap<String, SheetFile>()
    private val pages = before.hierarchy.places.mapTo(HashSet()) { it.page }

    /** The symbols that were pasted, by their sheets. */
    private val pasted = HashSet<Pair<UuidPath, Uuid>>()

    private fun newId() = Uuid.random(random)

    /** The file at [path], or that which was at [source] where it was copied. */
    private fun fileOf(path: String, source: String): SheetFile? = files[path] ?: before.files[path] ?: fragment.files[source]

    fun pasted(): Outcome<Schematic> {
        val sheets = fragment.items.filterIsInstance<Sheet>()
        sheets.find { showsItself(it, path, fragment.path, HashSet()) }
            ?.let { return Outcome.Refused("The sheet ${it.name} would show the sheet it is on") }
        val lost = lost()
        val ids = command.newIds(random) + lost.associateWith { it }
        val groups = target.items.items.filterIsInstance<Group>().mapTo(HashSet()) { it.name }
        val items = fragment.items.filter { it !is Sheet }.map { item ->
            when (val moved = item.moved(command.by).renamed(ids.getValue(item.id), isLocked = false)) {
                is Symbol -> symbol(moved, isBack = moved.id in lost)
                is RuleArea -> moved.copy(instances = instances(moved))
                is Group -> moved.copy(
                    name = if (moved.name.isEmpty()) "" else freeName(moved.name, groups).also(groups::add),
                    members = moved.members.mapNotNullTo(LinkedHashSet(), ids::get),
                )
                else -> moved
            }
        } + sheets(sheets, ids)
        val draft = SheetDraft(target, newId())
        val handles = items.map(draft::add)
        draft.settle(handles)
        return Outcome.Done(numbered(before.withFiles(before.files + files + (path to draft.done()))))
    }

    /** The ids of the items that nothing in the design has. */
    private fun lost(): Set<Uuid> {
        if (!command.keepsLost) return emptySet()
        val ids = fragment.items.mapTo(HashSet()) { it.id }
        for (file in before.files.values) file.items.forEach { _, item -> ids -= item.id }
        return ids
    }

    /** Whether [sheet] in the file at [path], which was at [source], leads back to where it is pasted. */
    private fun showsItself(sheet: Sheet, path: String, source: String, seen: MutableSet<String>): Boolean {
        val file = settings.pathOf(sheet.fileName, path)
        if (file == this.path) return true
        if (!seen.add(file)) return false
        val sourceFile = settings.pathOf(sheet.fileName, source)
        return fileOf(file, sourceFile)?.items?.items.orEmpty().any { it is Sheet && showsItself(it, file, sourceFile, seen) }
    }

    /** The pasted [symbol]. One that [isBack] is what it was wherever its sheet is shown. */
    private fun symbol(symbol: Symbol, isBack: Boolean): Symbol {
        var libraryName = symbol.libraryName
        (fragment.symbols[libraryName] ?: target.symbols[libraryName])?.let { library ->
            val (kept, name) = target.keeping(library, libraryName)
            target = kept
            libraryName = name
        }
        for (name in symbol.instances.flatMap { it.variants.values }.mapNotNull { it.symbol?.toString() }) {
            if (name !in target.symbols) fragment.symbols[name]?.let { target = target.copy(symbols = target.symbols + (name to it)) }
        }
        val own = symbol.instanceOf(fragment.from)
        for (place in places) pasted += place.path to symbol.id
        val instances = places.map { place -> if (isBack) symbol.instanceOf(place.path, fragment.from) else own.at(place.path) }
        return symbol.copy(
            localName = libraryName.takeIf { it != symbol.source.toString() },
            unit = own.unit,
            pins = symbol.pins.map { it.copy(id = newId()) },
            instances = instances,
            fields = symbol.fields.map { if (it.kind == FieldKind.REFERENCE) it.withText(own.reference) else it },
        )
    }

    /** What the symbol was where [path] leads to. */
    private fun Symbol.instanceOf(path: UuidPath): SymbolInstance =
        (instance(path) ?: SymbolInstance(path, fields.find(FieldKind.REFERENCE)?.text.orEmpty(), unit)).let {
            if (command.numbers == PastedNumbers.REMOVE) it.copy(reference = withoutNumber(it.reference)) else it
        }

    /** What the symbol was where [path] leads to, or else what it was at [other], for that path. */
    private fun Symbol.instanceOf(path: UuidPath, other: UuidPath) = instanceOf(if (instance(path) != null) path else other).at(path)

    private fun SymbolInstance.at(path: UuidPath) = copy(path = path, project = this@Paster.project)

    private fun instances(area: RuleArea): List<AreaInstance> {
        val own = area.instances.find { it.path == fragment.from } ?: return emptyList()
        return places.map { AreaInstance(it.path, project, own.variants) }
    }

    /** The sheets with names, pages and suffixes of their own, and the files that they need. */
    private fun sheets(sheets: List<Sheet>, ids: Map<Uuid, Uuid>): List<Sheet> {
        val names = target.items.items.filterIsInstance<Sheet>().mapTo(HashSet()) { it.name }
        val suffixes = before.hierarchy.places.mapNotNullTo(HashSet()) { it.sheet?.fields?.find(FieldKind.REFERENCE_SUFFIX)?.text }
        return sheets.sortedBy { it.name }.map { sheet ->
            val id = ids.getValue(sheet.id)
            val name = freeName(sheet.name, names).also(names::add)
            val fields = sheet.moved(command.by).let { it as Sheet }.fields.map { field ->
                when (field.kind) {
                    FieldKind.SHEET_NAME -> field.withText(name)
                    FieldKind.REFERENCE_SUFFIX -> field.withText(nextSuffix(field.text, suffixes).also(suffixes::add))
                    else -> field
                }
            }
            for (place in places) paste(sheet, path, fragment.path, fragment.from + sheet.id, place.path + id)
            (sheet.moved(command.by) as Sheet).copy(
                id = id,
                fields = fields,
                pins = sheet.pins.map { it.copy(id = newId(), at = it.at + command.by) },
                instances = places.map { page(sheet, fragment.from, it.path) },
                isLocked = false,
            )
        }
    }

    private fun page(sheet: Sheet, from: UuidPath, to: UuidPath): SheetInstance {
        val page = generateSequence(1) { it + 1 }.map(Int::toString).first { it !in pages }
        pages += page
        return SheetInstance(to, page, project, sheet.instance(from)?.variants.orEmpty())
    }

    /** Makes what [sheet] shows part of the design at [to] too, as it was at [from]. It is in the file at [path], once at [source]. */
    private fun paste(sheet: Sheet, path: String, source: String, from: UuidPath, to: UuidPath) {
        val file = settings.pathOf(sheet.fileName, path)
        val sourceFile = settings.pathOf(sheet.fileName, source)
        val shown = fileOf(file, sourceFile) ?: return
        val isNew = file !in before.files && file !in files
        val nested = ArrayList<Sheet>()
        files[file] = shown.mapItems { item ->
            when (item) {
                is Symbol -> {
                    pasted += to to item.id
                    item.copy(instances = item.instances.unless(isNew).filter { it.path != to } + item.instanceOf(to, from))
                }
                is Sheet -> {
                    nested += item
                    item.copy(instances = item.instances.unless(isNew).filter { it.path != to } + page(item, from, to))
                }
                is RuleArea -> {
                    val own = item.instances.find { it.path == from }?.let { AreaInstance(to, project, it.variants) }
                    item.copy(instances = item.instances.unless(isNew).filter { it.path != to } + listOfNotNull(own))
                }
                else -> item
            }
        }
        for (below in nested) paste(below, file, sourceFile, from + below.id, to + below.id)
    }

    private fun <T> List<T>.unless(isNew: Boolean) = if (isNew) emptyList() else this

    /** Gives numbers to pasted symbols that need new ones. Symbols of power always do. */
    private fun numbered(design: Schematic): Schematic {
        val symbols = PlacedSymbols(design)
        val chosen = symbols.all.filter { it.place.path to it.symbol.id in pasted }
            .filter { command.numbers == PastedNumbers.UNIQUE || NumberedSymbol(it, symbols).isPseudo }
        if (chosen.isEmpty()) return design
        return (design.withNumbers(chosen, OldNumbers.MOVE) as? NumberingResult.Done)?.schematic ?: design
    }
}
