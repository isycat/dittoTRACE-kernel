package dittotrace.schematic.files

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.expressions.Surroundings
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SchematicSettings
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.Variant
import dittotrace.schematic.mapItems
import dittotrace.testkit.kicadFile

internal const val DATA = "qa/data/eeschema"

/** Loads one of the schematics that KiCad's own tests use. */
internal fun loadKicad(name: String): LoadedSchematic =
    checkNotNull(loadSchematicProject("$DATA/$name.kicad_sch") { path -> runCatching { kicadFile(path) }.getOrNull() })

internal fun kicadSchematic(name: String): Schematic = loadKicad(name).schematic

/** Loads what [saveSchematic] gave. */
internal fun reload(files: Map<String, ByteArray>, of: Schematic, settings: SchematicSettings = of.settings): LoadedSchematic =
    checkNotNull(loadSchematic(of.tops.map { TopSheetFile(it.file, it.id, it.name) }, settings, files::get))

internal fun Schematic.changing(change: (SchematicItem) -> SchematicItem): Schematic =
    withFiles(files.mapValues { (_, file) -> file.mapItems(change) })

internal fun Schematic.changingSymbol(id: Uuid, change: (Symbol) -> Symbol): Schematic =
    changing { if (it is Symbol && it.id == id) change(it) else it }

internal fun Schematic.changingSheet(id: Uuid?, change: (Sheet) -> Sheet): Schematic =
    changing { if (it is Sheet && it.id == id) change(it) else it }

internal fun Schematic.showing(file: String): List<SheetPlace> = hierarchy.places.filter { it.file?.endsWith("/$file") == true }

internal fun Schematic.places(id: Uuid): List<PlacedSymbol> = PlacedSymbols(this).all.filter { it.symbol.id == id }

/** This with a [reference] and a variant's changes for the symbol [id] where [place] is. */
internal fun Schematic.withInstance(id: Uuid, place: SheetPlace, change: (SymbolInstance) -> SymbolInstance): Schematic =
    changingSymbol(id) { symbol -> symbol.copy(instances = symbol.instances.map { if (it.path == place.path) change(it) else it }) }

internal fun Schematic.withReference(id: Uuid, place: SheetPlace, reference: String): Schematic =
    withInstance(id, place) { it.copy(reference = reference, lacksSuffix = false) }

internal fun Schematic.withVariant(id: Uuid, name: String, vararg fields: Pair<String, String>): Schematic =
    withInstance(id, hierarchy.places.first()) { it.copy(variants = it.variants + (name to Variant(fields = mapOf(*fields)))) }

internal fun userField(name: String, text: String, kind: FieldKind = FieldKind.USER): Field =
    Field(kind, name, StyledText(text, TextFormat(Point(12700, 12700))), Point.ZERO)

internal fun Schematic.withSuffixes(vararg suffixes: Pair<SheetPlace, String>): Schematic = suffixes.fold(this) { sum, (place, suffix) ->
    sum.changingSheet(place.sheet?.id) { sheet ->
        val others = sheet.fields.filter { it.kind != FieldKind.REFERENCE_SUFFIX }
        sheet.copy(fields = others + userField("Reference Suffix", suffix, FieldKind.REFERENCE_SUFFIX))
    }
}.let { it.withSettings(it.settings.copy(usesReferenceSuffixes = true)) }

internal fun texts(schematic: Schematic, variant: String = ""): SchematicTexts =
    SchematicTexts(PlacedSymbols(schematic, variant), StoppedClock)

internal object StoppedClock : Surroundings {
    override fun now(): Long = 1_700_000_000

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}
