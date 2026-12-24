package dittotrace.schematic.editing

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.Numbering
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.schematic.mapItems
import dittotrace.testkit.kicadFile
import kotlin.test.assertIs

private const val DATA = "qa/data/eeschema"

/** A schematic of KiCad's tests that is edited again and again. */
internal class Edited(var schematic: Schematic) {
    constructor(name: String) : this(
        checkNotNull(loadSchematicProject("$DATA/$name.kicad_sch") { path -> runCatching { kicadFile(path) }.getOrNull() }).schematic,
    )

    val placed: List<PlacedSymbol> get() = PlacedSymbols(schematic).all
    val root: SheetPlace get() = schematic.hierarchy.places.first()

    fun showing(file: String): List<SheetPlace> = schematic.hierarchy.places.filter { it.file?.endsWith("/$file") == true }

    fun at(place: SheetPlace, id: Uuid): PlacedSymbol = placed.first { it.symbol.id == id && it.place.path == place.path }

    fun at(place: SheetPlace, reference: String, unit: Int = 1): Uuid =
        placed.first { it.place.path == place.path && it.unit == unit && reference(it) == reference }.symbol.id

    fun reference(it: PlacedSymbol): String = PlacedSymbols(schematic).reference(it, withUnit = false)

    fun reference(place: SheetPlace, id: Uuid): String = reference(at(place, id))

    fun base(place: SheetPlace, id: Uuid): String = at(place, id).baseReference

    fun edit(id: Uuid, change: (Symbol) -> Symbol) {
        schematic = schematic.withFiles(
            schematic.files.mapValues { (_, file) -> file.mapItems { if (it is Symbol && it.id == id) change(it) else it } },
        )
    }

    fun setBase(place: SheetPlace, id: Uuid, reference: String) = edit(id) { symbol ->
        symbol.copy(instances = symbol.instances.map { if (it.path == place.path) it.copy(reference = reference) else it })
    }

    fun setUnit(place: SheetPlace, id: Uuid, unit: Int) = edit(id) { symbol ->
        symbol.copy(instances = symbol.instances.map { if (it.path == place.path) it.copy(unit = unit) else it })
    }

    fun setNumbering(numbering: Numbering) {
        schematic = schematic.withNumbering(numbering)
    }

    fun useSuffixes(uses: Boolean) {
        schematic = schematic.withSettings(schematic.settings.copy(usesReferenceSuffixes = uses))
    }

    fun setSheetField(place: SheetPlace, kind: FieldKind, name: String, text: String) {
        schematic = schematic.withFiles(
            schematic.files.mapValues { (_, file) ->
                file.mapItems {
                    if (it is Sheet && it.id == place.sheet?.id) {
                        it.copy(fields = it.fields.filter { field -> field.name != name } + Field(kind, name, styled(text)))
                    } else {
                        it
                    }
                }
            },
        )
    }

    fun setSuffixes(vararg suffixes: Pair<SheetPlace, String>) {
        for ((place, suffix) in suffixes) setSheetField(place, FieldKind.REFERENCE_SUFFIX, "Reference Suffix", suffix)
        useSuffixes(true)
    }

    fun number(chosen: List<PlacedSymbol>? = null, old: OldNumbers = OldNumbers.KEEP): List<ReferenceChange> {
        val done = assertIs<NumberingResult.Done>(schematic.withNumbers(chosen, old))
        schematic = done.schematic
        return done.changes
    }

    fun numberNew(place: SheetPlace, id: Uuid) {
        schematic = schematic.withNumbersForNew(place.file.orEmpty(), id).schematic
    }

    /** How many symbols are called as another one of the same unit is. */
    fun duplicates(): Int {
        val names = placed.filter { !it.baseReference.startsWith("#") }.map { reference(it) to it.unit }
        return names.size - names.distinct().size
    }
}

internal fun styled(text: String) = StyledText(text, TextFormat(Point(12700, 12700)))

/** A symbol called [reference] at the place of [path] and [x]. */
internal fun symbol(library: LibrarySymbol, place: SheetPlace, reference: String, value: String, x: Int): Symbol = Symbol(
    id = Uuid.random(),
    source = library.id,
    at = Point(x, 0),
    fields = listOf(Field(FieldKind.REFERENCE, "Reference", styled(reference)), Field(FieldKind.VALUE, "Value", styled(value))),
    instances = listOf(SymbolInstance(place.path, reference)),
)

internal fun library(name: String) = LibrarySymbol(LibraryId("", name))
