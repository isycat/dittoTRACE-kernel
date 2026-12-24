package dittotrace.schematic

import dittotrace.expressions.TextUse
import dittotrace.model.EmbeddedFiles
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.nets.NetClasses

/** A sheet that no other sheet shows. [file] is the path of its file, and [page] its number. */
data class TopSheet(val id: Uuid, val file: String, val name: String = "", val page: String = "")

/** What a whole project says about its schematic. */
data class SchematicSettings(
    /** The name that instances of symbols and sheets carry for this project. */
    val project: String = "",
    val folder: String = "",
    val variables: Map<String, String> = emptyMap(),

    /** Names of fields that every symbol can have. */
    val fieldNames: List<String> = emptyList(),

    /** What stands between a reference and its unit, as the point in `U1.A`. */
    val unitSeparator: String = "",

    /** What the first unit is called: a letter or a digit. */
    val firstUnit: Char = 'A',

    /** The variants of the design, and what they are for. */
    val variants: Map<String, String> = emptyMap(),

    /** Whether references end in the suffixes that sheets have for them. */
    val usesReferenceSuffixes: Boolean = false,

    /** How global labels say on which pages they are. */
    val pageReferences: PageReferences = PageReferences(),
    val netClasses: NetClasses = NetClasses(),

    /** Buses that the project names; null where the sheets do so. */
    val busAliases: List<BusAlias>? = null,
) {
    private val texts by lazy(LazyThreadSafetyMode.PUBLICATION) { plainTexts(variables) }

    /** The path of the file that a sheet calls [name], where the sheet is in the file at [from]. */
    fun pathOf(name: String, from: String?): String {
        val text = texts.resolved(name, TextUse.ADDRESS).replace('\\', '/')
        val isAbsolute = text.startsWith("/") || DRIVE.matches(text)
        val base = from?.substringBeforeLast('/', "") ?: folder
        return Schematic.normalized(if (isAbsolute || base.isEmpty()) text else "$base/$text")
    }

    private companion object {
        val DRIVE = Regex("[A-Za-z]:/.*")
    }
}

/** How a list of pages is written: between [prefix] and [suffix], without the page it is on where not [hasOwnPage]. */
data class PageReferences(val prefix: String = "[", val suffix: String = "]", val hasOwnPage: Boolean = true, val isShort: Boolean = false)

/** A whole schematic: its files by path, and the sheets at its top. Other sheets are items on these. */
class Schematic private constructor(
    val files: Map<String, SheetFile>,
    val tops: List<TopSheet>,
    val settings: SchematicSettings,
    val embedded: EmbeddedFiles,
    knownHierarchy: Hierarchy?,
) {
    constructor(
        files: Map<String, SheetFile>,
        tops: List<TopSheet>,
        settings: SchematicSettings = SchematicSettings(),
        embedded: EmbeddedFiles = EmbeddedFiles.NONE,
    ) : this(files, tops, settings, embedded, null)

    private val lazyHierarchy = if (knownHierarchy !=
        null
    ) {
        lazyOf(knownHierarchy)
    } else {
        lazy(LazyThreadSafetyMode.PUBLICATION) { Hierarchy.of(this) }
    }

    /** The sheets in their places. An edit that changes no sheet keeps the one there is. */
    val hierarchy: Hierarchy by lazyHierarchy

    fun fileAt(place: SheetPlace): SheetFile? = place.file?.let(files::get)

    /** This with [file] at [path]. */
    fun withFile(path: String, file: SheetFile): Schematic {
        val before = files[path]
        var isSame = before != null
        if (before != null) file.items.changesSince(before.items) { _, old, new -> if (old is Sheet || new is Sheet) isSame = false }
        val known = if (isSame && lazyHierarchy.isInitialized()) hierarchy else null
        return Schematic(files + (path to file), tops, settings, embedded, known)
    }

    fun withFiles(files: Map<String, SheetFile>): Schematic = Schematic(files, tops, settings, embedded)

    fun withTops(tops: List<TopSheet>): Schematic = Schematic(files, tops, settings, embedded)

    fun withSettings(settings: SchematicSettings): Schematic = Schematic(files, tops, settings, embedded)

    fun withEmbedded(embedded: EmbeddedFiles): Schematic = Schematic(
        files,
        tops,
        settings,
        embedded,
        lazyHierarchy.takeIf {
            it.isInitialized()
        }?.value,
    )

    /** This with the sheet at [place] numbered [page]. */
    fun withPage(place: SheetPlace, page: String): Schematic = withPages(mapOf(place to page))

    fun withPages(pages: Map<SheetPlace, String>): Schematic {
        val ofTops = pages.entries.filter { it.key.sheet == null }.associate { it.key.top.id to it.value }
        val inFiles = pages.entries.filter { it.key.sheet != null }.groupBy { it.key.parent?.file }
        val changed = files.toMutableMap()
        for ((path, entries) in inFiles) {
            if (path == null) continue
            val bySheet = entries.groupBy { it.key.sheet?.id }
            changed[path] = files.getValue(path).mapItems { item ->
                val own = bySheet[item.id]
                if (own != null &&
                    item is Sheet
                ) {
                    own.fold(item) { sheet, (place, page) -> sheet.withPage(checkNotNull(place.parent).path, page) }
                } else {
                    item
                }
            }
        }
        return Schematic(changed, tops.map { top -> ofTops[top.id]?.let { top.copy(page = it) } ?: top }, settings, embedded)
    }

    private fun Sheet.withPage(path: UuidPath, page: String): Sheet {
        val known = instance(path) ?: SheetInstance(path, "", settings.project)
        return copy(instances = instances.filter { it.path != path } + known.copy(page = page))
    }

    companion object {
        /** The [path] without `.` and `..` steps, where it can do without. */
        fun normalized(path: String): String {
            val steps = mutableListOf<String>()
            for (step in path.split('/')) {
                when {
                    step == "." || (step.isEmpty() && steps.isNotEmpty()) -> Unit
                    step == ".." && steps.isNotEmpty() && steps.last() !in listOf("", "..") -> steps.removeLast()
                    else -> steps += step
                }
            }
            return steps.joinToString("/").let { if (path.startsWith("/")) it else it.removePrefix("/") }
        }
    }
}

/** The file with the item that has the id of [item] replaced by it. */
fun SheetFile.withItem(item: SchematicItem): SheetFile {
    var handle = -1
    items.forEach { at, old -> if (old.id == item.id) handle = at }
    require(handle >= 0) { "no item ${item.id} on this sheet" }
    return copy(items = items.edited { set(handle, item) })
}

/** The file with what [change] makes of each item. */
inline fun SheetFile.mapItems(crossinline change: (SchematicItem) -> SchematicItem): SheetFile {
    val editor = items.edit()
    var isChanged = false
    items.forEach { handle, item ->
        val changed = change(item)
        if (changed !== item) {
            editor[handle] = changed
            isChanged = true
        }
    }
    return if (isChanged) copy(items = editor.table()) else this
}

/** The path of what stands on the sheet at this path. */
internal operator fun UuidPath.plus(item: SchematicItem): UuidPath = this + item.id
