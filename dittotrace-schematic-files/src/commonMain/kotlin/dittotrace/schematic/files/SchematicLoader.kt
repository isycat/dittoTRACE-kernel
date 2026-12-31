package dittotrace.schematic.files

import dittotrace.model.EmbeddedFiles
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.model.normalizedPath
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Hierarchy
import dittotrace.schematic.PinType
import dittotrace.schematic.PowerScope
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicSettings
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.TopSheet
import dittotrace.schematic.editing.SheetDraft
import dittotrace.schematic.editing.addJunction
import dittotrace.schematic.editing.missingJunctions
import dittotrace.schematic.mapItems
import dittotrace.schematic.renamed
import dittotrace.syntax.SyntaxError
import kotlin.random.Random

/** What went wrong with one of the files of a schematic, whose other files are still there. */
sealed interface FileProblem {
    val path: String

    data class Missing(override val path: String) : FileProblem

    data class Unreadable(override val path: String, val error: SyntaxError) : FileProblem

    /** The file would hold itself, by way of a sheet on it. */
    data class Loop(override val path: String) : FileProblem

    data class Warning(override val path: String, val text: String) : FileProblem
}

/** A schematic from its files. [version] is that of the first file. */
class LoadedSchematic(val schematic: Schematic, val version: Int, val problems: List<FileProblem>)

/** A sheet at the top as a project names it. Without an [id] it has the one that its file gives. */
data class TopSheetFile(val file: String, val id: Uuid? = null, val name: String = "")

/** Reads the schematic whose outermost sheet is the file at [path]. [read] gives the bytes of a file, or null where there is none. */
fun loadSchematic(path: String, settings: SchematicSettings = SchematicSettings(), read: (path: String) -> ByteArray?): LoadedSchematic? =
    loadSchematic(listOf(TopSheetFile(path)), settings, read)

/**
 * Reads the schematic with the sheets [tops] at its top. Files that are not there or cannot be read are left out and told of;
 * null where that leaves no sheet at the top. What older versions kept in other ways is brought to the way it is kept now.
 */
fun loadSchematic(tops: List<TopSheetFile>, settings: SchematicSettings, read: (path: String) -> ByteArray?): LoadedSchematic? {
    val found = FileCollector(settings, read)
    for (top in tops) found.add(normalizedPath(top.file))
    val present = tops.mapNotNull { top -> found.files[normalizedPath(top.file)]?.let { top to it } }
    if (present.isEmpty()) return null
    val (firstTop, first) = present.first()
    val project = settings.project.ifEmpty { firstTop.file.substringAfterLast('/').substringBeforeLast('.') }
    val sheets = present.map { (top, file) ->
        TopSheet(
            top.id ?: file.sheet.id,
            normalizedPath(top.file),
            top.name.ifEmpty { if (tops.size == 1) "Root" else "" },
            file.page.orEmpty(),
        )
    }
    val plain = Schematic(
        found.files.mapValues { it.value.sheet },
        sheets,
        settings.copy(project = project),
        first.files,
        first.netChains,
    )
    val schematic = SchematicUpdate(plain, first).updated()
    val loops = schematic.hierarchy.loops.map { FileProblem.Loop(settings.pathOf(it.sheet?.fileName.orEmpty(), it.parent?.file)) }
    return LoadedSchematic(schematic, first.version, found.problems + loops.distinct())
}

private class FileCollector(private val settings: SchematicSettings, private val read: (String) -> ByteArray?) {
    val files = LinkedHashMap<String, SchematicFile>()
    val problems = mutableListOf<FileProblem>()
    private val seen = HashSet<String>()

    fun add(start: String) {
        val waiting = ArrayDeque(listOf(start))
        while (waiting.isNotEmpty()) {
            val path = waiting.removeFirst()
            val file = (if (seen.add(path)) load(path) else null) ?: continue
            files[path] = file
            file.sheet.items.forEach { _, item -> if (item is Sheet) waiting += settings.pathOf(item.fileName, path) }
        }
    }

    private fun load(path: String): SchematicFile? {
        val bytes = read(path)
        if (bytes == null) {
            problems += FileProblem.Missing(path)
            return null
        }
        return try {
            readSchematicFile(bytes).also { file -> file.warnings.mapTo(problems) { FileProblem.Warning(path, it) } }
        } catch (error: SyntaxError) {
            problems += FileProblem.Unreadable(path, error)
            null
        }
    }
}

/** Brings a schematic just read to the way it is kept in memory, step by step. */
private class SchematicUpdate(private var schematic: Schematic, private val first: SchematicFile) {
    private val project = schematic.settings.project

    fun updated(): Schematic {
        schematic = schematic.withFiles(schematic.files.mapValues { it.value.withOwnIds() })
        takeSuffixesOff()
        if (first.version < Versions.PATHS_FROM_ROOT) takeOldInstances()
        takeOldPages()
        if (first.version < POWER_BY_VALUE) namePowerSymbols()
        keepOneInstanceForEachPlace()
        numberPages()
        nameVariants()
        if (first.version < Versions.WRITTEN) {
            schematic = schematic.withFiles(
                schematic.files.mapValues { it.value.withMissingJunctions() },
            )
        }
        return schematic
    }

    /** The sheet with a new id for each item that has the one of an item before it, as copies of a design block once had. */
    private fun SheetFile.withOwnIds(): SheetFile {
        val taken = HashSet<Uuid>()
        val random = Random(id.high xor id.low)
        return mapItems { if (taken.add(it.id)) it else it.renamed(Uuid.random(random)) }
    }

    /** The sheet with the dots that older versions took for granted. Where files of now have none, wires cross on purpose. */
    private fun SheetFile.withMissingJunctions(): SheetFile {
        val draft = SheetDraft(this, id)
        val missing = draft.missingJunctions(items.handles.asList())
        if (missing.isEmpty()) return this
        missing.forEach { draft.addJunction(it) }
        return draft.done()
    }

    private inline fun mapSymbols(crossinline change: (file: String, sheet: SheetFile, symbol: Symbol) -> Symbol) {
        schematic = schematic.withFiles(
            schematic.files.mapValues { (path, sheet) -> sheet.mapItems { if (it is Symbol) change(path, sheet, it) else it } },
        )
    }

    private fun takeSuffixesOff() {
        val changes = SuffixRemoval(schematic).changes
        if (changes.isEmpty()) return
        mapSymbols { _, _, symbol ->
            if (symbol.instances.none { (symbol.id to it.path) in changes }) return@mapSymbols symbol
            symbol.copy(instances = symbol.instances.map { changes[symbol.id to it.path] ?: it })
        }
    }

    private fun takeOldInstances() {
        val old = first.symbolInstances.associateBy { it.instance.path }
        if (old.isEmpty()) return
        mapSymbols { file, _, symbol ->
            schematic.hierarchy.showing(file).fold(symbol) { sum, place ->
                old[place.path + symbol.id]?.let { sum.with(it, place.path) } ?: sum
            }
        }
    }

    private fun Symbol.with(old: OldSymbolInstance, path: UuidPath): Symbol {
        val texts = mapOf(
            FieldKind.REFERENCE to old.instance.reference,
            FieldKind.VALUE to old.value,
            FieldKind.FOOTPRINT to old.footprint,
        )
        return copy(
            instances = instances.filter { it.path != path } + SymbolInstance(path, old.instance.reference, old.instance.unit, project),
            fields = fields.map { field -> texts[field.kind]?.takeIf { it.isNotEmpty() }?.let(field::withText) ?: field },
        )
    }

    private fun takeOldPages() {
        val pages = first.sheetInstances.associate { it.path to it.page }
        val found = schematic.hierarchy.places.filter { it.path in pages }
        if (found.isNotEmpty()) schematic = schematic.withPages(found.associateWith { pages.getValue(it.path) })
    }

    /** Power symbols once gave their net the name of a hidden pin, and now give it their value. */
    private fun namePowerSymbols() = mapSymbols { _, sheet, symbol ->
        val library = sheet.librarySymbol(symbol)
        val pin = library?.pins?.firstOrNull()
        if (pin == null || library.power != PowerScope.GLOBAL || pin.type != PinType.POWER_INPUT || pin.isVisible) return@mapSymbols symbol
        symbol.copy(fields = symbol.fields.map { if (it.kind == FieldKind.VALUE) it.withText(pin.name) else it })
    }

    private fun keepOneInstanceForEachPlace() {
        val hierarchy = schematic.hierarchy
        mapSymbols { file, _, symbol ->
            val paths = hierarchy.showing(file).map { it.path }
            val known = symbol.instances.associateBy { it.path }
            val source = symbol.instances.find { it.project == project } ?: symbol.instances.firstOrNull()
            val made = paths.filter { it !in known }.map { path ->
                source?.copy(path = path, project = project)
                    ?: SymbolInstance(path, symbol.field(FieldKind.REFERENCE)?.text.orEmpty(), symbol.unit, project)
            }
            val valid = paths.toHashSet()
            val kept = symbol.instances.filter { it.project != project || it.path in valid }
            if (made.isEmpty() && kept.size == symbol.instances.size) symbol else symbol.copy(instances = kept + made)
        }
        schematic = schematic.withFiles(
            schematic.files.mapValues { (file, sheet) ->
                val valid = hierarchy.showing(file).mapTo(HashSet()) { it.path }
                sheet.mapItems { item ->
                    if (item !is Sheet || item.instances.all { it.project != project || it.path in valid }) return@mapItems item
                    item.copy(instances = item.instances.filter { it.project != project || it.path in valid })
                }
            },
        )
    }

    /** Numbers the pages where none has a number, and otherwise those that have none or one that is taken. */
    private fun numberPages() {
        val places = schematic.hierarchy.places
        val reserved = places.mapNotNullTo(HashSet()) { it.page.ifEmpty { null } }
        val taken = HashSet<String>()
        val free = generateSequence(1) { it + 1 }.map { it.toString() }.filter { it !in reserved }.iterator()
        val changes = places.filter { it.page.isEmpty() || !taken.add(it.page) }.associateWith { free.next() }
        if (changes.isNotEmpty()) schematic = schematic.withPages(changes)
    }

    private fun nameVariants() {
        val names = HashSet<String>()
        for (sheet in schematic.files.values) {
            sheet.items.forEach { _, item ->
                when (item) {
                    is Symbol -> item.instances.forEach { names += it.variants.keys }
                    is Sheet -> item.instances.forEach { names += it.variants.keys }
                    else -> Unit
                }
            }
        }
        val settings = schematic.settings
        if (!settings.variants.keys.containsAll(names)) {
            schematic = schematic.withSettings(settings.copy(variants = names.sorted().associateWith { "" } + settings.variants))
        }
    }

    private companion object {
        /** From this version on the value of a power symbol names its net. */
        const val POWER_BY_VALUE = 20230221
    }
}

/**
 * Finds the references without the suffixes of their sheets. A unit of a part that is also on a sheet of a lower suffix was
 * saved with that one.
 */
private class SuffixRemoval(private val schematic: Schematic) {
    private data class Part(val reference: String, val source: String, val suffix: String)

    private class Unit(val symbol: Symbol, val instance: SymbolInstance, val suffix: String, val base: String?)

    val changes = HashMap<Pair<Uuid, UuidPath>, SymbolInstance>()

    private val units = mutableListOf<Unit>()
    private val parts = HashMap<Part, MutableSet<Int>>()

    init {
        val hierarchy: Hierarchy = schematic.hierarchy
        if (hierarchy.hasReferenceSuffixes) {
            for (place in hierarchy.places) schematic.fileAt(place)?.let { collect(it, place.path, place.referenceSuffix) }
            val suffixes = hierarchy.places.map { it.referenceSuffix }.distinct().sorted()
            for (unit in units) change(unit.symbol, unit.instance, shared(unit, suffixes) ?: unit.base)
        }
    }

    private fun collect(file: SheetFile, path: UuidPath, suffix: String) = file.items.forEach { _, item ->
        val instance = (item as? Symbol)?.instance(path) ?: return@forEach
        val base = without(instance.reference, suffix)
        if ((file.librarySymbol(item)?.unitCount ?: 1) < 2) {
            if (suffix.isNotEmpty()) change(item, instance, base)
            return@forEach
        }
        val own = if (suffix.isEmpty()) instance.reference else base
        if (own != null) parts.getOrPut(Part(own, item.source.toString(), suffix)) { HashSet() } += instance.unit
        if (suffix.isNotEmpty()) units += Unit(item, instance, suffix, base)
    }

    private fun shared(unit: Unit, suffixes: List<String>): String? {
        for (suffix in suffixes) {
            if (suffix >= unit.suffix) return null
            val base = (if (suffix.isEmpty()) unit.instance.reference else without(unit.instance.reference, suffix)) ?: continue
            val part = parts[Part(base, unit.symbol.source.toString(), suffix)] ?: continue
            if (part.add(unit.instance.unit)) return base
        }
        return null
    }

    private fun change(symbol: Symbol, instance: SymbolInstance, base: String?) {
        val changed = when {
            base != null -> instance.copy(reference = base)
            instance.reference.endsWith('?') -> return
            else -> instance.copy(lacksSuffix = true)
        }
        changes[symbol.id to instance.path] = changed
    }

    private fun without(reference: String, suffix: String): String? =
        if (suffix.isEmpty() || reference.length <= suffix.length || reference.endsWith('?') || !reference.endsWith(suffix)) {
            null
        } else {
            reference.removeSuffix(suffix)
        }
}

/** The bytes of every file of [schematic], by path. */
fun saveSchematic(schematic: Schematic): Map<String, ByteArray> = schematic.files.mapValues { saveSheet(schematic, it.key) }

/** The bytes of the file at [path]. The first sheet at the top also holds the chains of nets and the embedded files. */
fun saveSheet(schematic: Schematic, path: String): ByteArray {
    val hierarchy = schematic.hierarchy
    val speaker = hierarchy.first(path)?.path
    val valid = hierarchy.showing(path).mapTo(HashSet()) { it.path }
    val tops = schematic.tops.mapTo(HashSet()) { it.id }
    val project = schematic.settings.project

    fun isOwn(place: UuidPath) = place.steps.firstOrNull() in tops

    fun suffix(place: UuidPath) = if (schematic.settings.usesReferenceSuffixes) hierarchy[place]?.referenceSuffix.orEmpty() else ""

    fun saved(symbol: Symbol): Symbol {
        val first = speaker?.let(symbol::instance)
        val instances = symbol.instances.filter { !isOwn(it.path) || it.path in valid }.map {
            if (!isOwn(it.path)) return@map it
            it.copy(project = project, reference = if (it.reference.endsWith('?')) it.reference else it.reference + suffix(it.path))
        }
        return symbol.copy(
            instances = instances,
            unit = first?.unit ?: symbol.unit,
            fields = if (first ==
                null
            ) {
                symbol.fields
            } else {
                symbol.fields.map { if (it.kind == FieldKind.REFERENCE) it.withText(first.reference) else it }
            },
        )
    }

    fun saved(sheet: Sheet): Sheet = sheet.copy(
        instances = sheet.instances.filter {
            !isOwn(it.path) || it.path in valid
        }.map { if (isOwn(it.path)) it.copy(project = project) else it },
    )
    val sheet = schematic.files.getValue(path).mapItems { item ->
        when (item) {
            is Symbol -> saved(item)
            is Sheet -> saved(item)
            else -> item
        }
    }
    val top = schematic.tops.find { it.file == path }
    val isFirst = top != null && top === schematic.tops.first()
    return writeSchematicFile(
        SchematicFile(
            sheet,
            page = top?.page,
            files = if (isFirst) schematic.embedded else EmbeddedFiles.NONE,
            netChains = if (isFirst) schematic.netChains else emptyList(),
        ),
        hasEmbeddedFiles = isFirst,
    )
}
