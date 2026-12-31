package dittotrace.schematic.checks

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.expressions.Surroundings
import dittotrace.files.Json
import dittotrace.geometry.Point
import dittotrace.model.Severity
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.Line
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SheetFile
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.TopSheet
import dittotrace.schematic.connectivity.Connectivity
import dittotrace.schematic.connectivity.Nets
import dittotrace.schematic.files.checkSettings
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.simulation.LibraryFiles
import dittotrace.testkit.kicadFile

private const val DATA = "qa/data/eeschema"

internal object StoppedClock : Surroundings {
    override fun now(): Long = 1_700_000_000

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

/** What KiCad's tests look at when they check how things are wired. */
internal val WIRING_CHECKS: Set<Check> = setOf(
    Check.PIN_NOT_CONNECTED, Check.PIN_NOT_DRIVEN, Check.POWER_NOT_DRIVEN, Check.WIRED_HIDDEN_POWER, Check.PIN_CONFLICT_WARNING,
    Check.PIN_CONFLICT, Check.SHEET_PIN_MISMATCH, Check.NO_CONNECT_CONNECTED, Check.NO_CONNECT_LOOSE, Check.LABEL_LOOSE,
    Check.LABEL_OF_ONE_PIN, Check.SIMILAR_LABELS, Check.SIMILAR_POWER, Check.SIMILAR_LABEL_AND_POWER, Check.SINGLE_GLOBAL_LABEL,
    Check.UNIT_FOOTPRINTS_DIFFER, Check.UNIT_NETS_DIFFER, Check.NAMES_CONFLICT, Check.NOT_A_BUS_MEMBER, Check.BUSES_CONFLICT,
    Check.BUS_WIRED_TO_NET, Check.WIRES_LOOSE, Check.WIRE_END_LOOSE,
)

internal fun only(vararg checks: Check): CheckSettings =
    CheckSettings(Check.entries.associateWith { if (it in checks) Severity.ERROR else Severity.IGNORED })

/** A schematic that is edited and checked again and again. */
internal class Checked(
    var schematic: Schematic,
    var settings: CheckSettings = CheckSettings(),
    libraries: Libraries? = null,
    private val models: LibraryFiles? = null,
) {
    private val connectivity = Connectivity(StoppedClock)
    val checks = SchematicChecks(StoppedClock, libraries, models = models)
    var variant = ""

    val nets: Nets get() = connectivity.update(schematic, variant)

    fun find(vararg wanted: Check): List<Violation> {
        if (wanted.isNotEmpty()) settings = only(*wanted).copy(exclusions = settings.exclusions, grid = settings.grid)
        return checks.check(schematic, nets, settings, variant)
    }

    /** What a new start finds. */
    fun findAnew(): List<Violation> = SchematicChecks(
        StoppedClock,
        models = models,
    ).check(schematic, Connectivity(StoppedClock).update(schematic, variant), settings, variant)

    /** The places that show the file whose path ends in [name]. */
    fun places(name: String): List<SheetPlace> = schematic.hierarchy.places.filter { it.file?.endsWith(name) == true }

    fun file(place: SheetPlace): SheetFile = checkNotNull(schematic.fileAt(place))

    inline fun <reified T : SchematicItem> items(place: SheetPlace): List<T> = file(place).items.items.filterIsInstance<T>()

    fun set(place: SheetPlace, change: (SheetFile) -> SheetFile) {
        schematic = schematic.withFile(checkNotNull(place.file), change(file(place)))
    }

    /** Puts what [change] makes of each item in its place, or takes it away where that is null. */
    fun edit(place: SheetPlace, change: (SchematicItem) -> SchematicItem?) = set(place) { file ->
        val items = file.items.edited {
            file.items.forEach { handle, item ->
                val changed = change(item)
                if (changed == null) {
                    remove(handle)
                } else if (changed !== item) {
                    set(handle, changed)
                }
            }
        }
        file.copy(items = items)
    }

    fun edit(place: SheetPlace, id: Uuid, change: (SchematicItem) -> SchematicItem?) = edit(place) { if (it.id == id) change(it) else it }

    fun add(place: SheetPlace, vararg items: SchematicItem) =
        set(place) { file -> file.copy(items = file.items.edited { items.forEach { add(it) } }) }

    fun editLibrary(place: SheetPlace, symbol: Symbol, change: (LibrarySymbol) -> LibrarySymbol) = set(place) { file ->
        file.copy(symbols = file.symbols + (symbol.libraryName to change(file.symbols.getValue(symbol.libraryName))))
    }
}

/** One of the schematics that KiCad's tests use, with the settings of its project. */
internal fun kicadProject(name: String, libraries: Libraries? = null, folder: String = DATA, models: LibraryFiles? = null): Checked {
    fun read(path: String) = runCatching { kicadFile(path) }.getOrNull()
    val path = "$folder/$name.kicad_sch"
    val project = read("$folder/$name.kicad_pro")?.let { Json.parse(it.decodeToString()) as? Json.Object }
    return Checked(
        checkNotNull(loadSchematicProject(path, ::read)).schematic,
        project?.let(::checkSettings) ?: CheckSettings(),
        libraries,
        models,
    )
}

internal fun styled(text: String) = StyledText(text, TextFormat(Point(12700, 12700)))

internal fun field(name: String, text: String, at: Point = Point.ZERO): Field = Field(FieldKind.USER, name, styled(text), at)

internal fun label(text: String, at: Point, kind: Label.Kind = Label.Kind.LOCAL): Label = Label(Uuid.random(), kind, styled(text), at)

internal fun wire(start: Point, end: Point, kind: Line.Kind = Line.Kind.WIRE): Line = Line(Uuid.random(), kind, start, end)

internal fun Symbol.withText(kind: FieldKind, text: String): Symbol =
    copy(fields = fields.map { if (it.kind == kind) it.withText(text) else it })

/** This on the sheet at [path] as [unit] of the part [reference]. */
internal fun Symbol.numbered(path: UuidPath, reference: String = instance(path)?.reference.orEmpty(), unit: Int = this.unit): Symbol {
    val known = instance(path) ?: SymbolInstance(path, reference)
    return copy(instances = instances.filter { it.path != path } + known.copy(reference = reference, unit = unit))
}

/** A schematic of one sheet with [items], whose symbols are drawn from [libraries]. */
internal fun oneSheet(items: List<SchematicItem>, vararg libraries: LibrarySymbol): Checked {
    val file = SheetFile(Uuid.random(), symbols = libraries.associateBy { it.id.toString() }, items = Table.of(items))
    return Checked(Schematic(mapOf("a" to file), listOf(TopSheet(Uuid.random(), "a"))))
}
