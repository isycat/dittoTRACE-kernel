package dittotrace.schematic.files

import dittotrace.files.Json
import dittotrace.files.netClasses
import dittotrace.maths.rounded
import dittotrace.model.Uuid
import dittotrace.model.normalizedPath
import dittotrace.nets.NetClasses
import dittotrace.schematic.BusAlias
import dittotrace.schematic.DrawingStyle
import dittotrace.schematic.Numbering
import dittotrace.schematic.PageReferences
import dittotrace.schematic.SchematicSettings
import dittotrace.schematic.UsedReferences
import dittotrace.schematic.rememberingReferences
import dittotrace.syntax.SyntaxError

/** What a project file says about its schematic. [tops] are the sheets it names, with the paths of their files. */
data class SchematicProject(val settings: SchematicSettings, val tops: List<TopSheetFile> = emptyList())

/** Reads the parts of the `.kicad_pro` file at [path] that are about the schematic. */
fun schematicProject(path: String, file: Json.Object): SchematicProject {
    val folder = path.substringBeforeLast('/', "")
    val schematic = file.part("schematic")
    val drawing = schematic.part("drawing")
    val settings = SchematicSettings(
        project = path.substringAfterLast('/').substringBeforeLast('.'),
        folder = folder,
        variables = file.members("text_variables").mapNotNull { (name, text) -> (text as? Json.Text)?.let { name to it.value } }.toMap(),
        fieldNames = drawing.list("field_names").mapNotNull { (it as? Json.Object)?.text("name") },
        unitSeparator = schematic.letter("subpart_id_separator", 1..LAST_SEPARATOR)?.toString().orEmpty(),
        firstUnit = schematic.letter("subpart_first_id", '1'.code..'z'.code) ?: 'A',
        variants = schematic.list("variants").filterIsInstance<Json.Object>()
            .mapNotNull { entry -> entry.text("name")?.let { it to entry.text("description").orEmpty() } }.toMap(),
        usesReferenceSuffixes = schematic.flag("annotation.reused_sheet_suffixes") ?: false,
        numbering = numbering(schematic),
        pageReferences = pageReferences(drawing),
        style = drawingStyle(drawing),
        netClasses = (file["net_settings"] as? Json.Object)?.let(::netClasses) ?: NetClasses(),
        busAliases = (schematic["bus_aliases"] as? Json.Object)?.members?.mapNotNull { (name, members) -> alias(name, members) },
    )
    return SchematicProject(
        settings,
        schematic.list("top_level_sheets").filterIsInstance<Json.Object>().mapNotNull {
            topSheet(folder, it)
        },
    )
}

private fun Json.Object.part(name: String): Json.Object = get(name) as? Json.Object ?: Json.Object(emptyMap())

private fun Json.Object.letter(name: String, range: IntRange): Char? = whole(name)?.takeIf { it in range }?.toChar()

private fun numbering(schematic: Json.Object) = Numbering(
    Numbering.Order.entries.getOrNull(schematic.whole("annotation.sort_order") ?: 0) ?: Numbering.Order.BY_X,
    Numbering.Start.entries.getOrNull(schematic.whole("annotation.method") ?: 0) ?: Numbering.Start.AFTER_FIRST,
    schematic.whole("annotate_start_num") ?: 0,
    schematic.flag("reuse_designators") ?: true,
    schematic.text("used_designators")?.let(UsedReferences::parse) ?: UsedReferences.NONE,
)

private fun pageReferences(drawing: Json.Object): PageReferences {
    val usual = PageReferences()
    return PageReferences(
        drawing.text("intersheets_ref_prefix") ?: usual.prefix,
        drawing.text("intersheets_ref_suffix") ?: usual.suffix,
        drawing.flag("intersheets_ref_own_page") ?: usual.hasOwnPage,
        drawing.flag("intersheets_ref_short") ?: usual.isShort,
    )
}

private const val LAST_SEPARATOR = 126

/** Reads how sheets are drawn. What is out of the range KiCad allows counts as not given. */
private fun drawingStyle(drawing: Json.Object): DrawingStyle {
    val usual = DrawingStyle()
    fun length(name: String, least: Double) = drawing.number(name)?.takeIf { it in least..MOST_MILS }?.let { (it * MIL).rounded() }
    fun share(name: String) = drawing.number(name)?.takeIf { it in 0.0..2.0 }
    return DrawingStyle(
        lineWidth = length("default_line_thickness", LEAST_LINE) ?: usual.lineWidth,
        textOffset = share("text_offset_ratio") ?: usual.textOffset,
        labelMargin = share("label_size_ratio") ?: usual.labelMargin,
        pinMarkSize = length("pin_symbol_size", 0.0) ?: usual.pinMarkSize,
        junctionScale = drawing.whole("junction_size_choice")?.let(DrawingStyle.SCALES::getOrNull) ?: usual.junctionScale,
        hopScale = drawing.whole("hop_over_size_choice")?.let(DrawingStyle.SCALES::getOrNull) ?: usual.hopScale,
        marksNotFitted = drawing.flag("show_dnp_markers") ?: usual.marksNotFitted,
        dash = drawing.number("dashed_lines_dash_length_ratio") ?: usual.dash,
        gap = drawing.number("dashed_lines_gap_length_ratio") ?: usual.gap,
    )
}

private const val LEAST_LINE = 5.0
private const val MOST_MILS = 1000.0

private fun alias(name: String, members: Json): BusAlias? {
    val nets = (members as? Json.Array)?.items ?: return null
    return BusAlias(name, nets.mapNotNull { (it as? Json.Text)?.value?.trim()?.ifEmpty { null } })
}

private fun topSheet(folder: String, entry: Json.Object): TopSheetFile? {
    val file = entry.text("filename")?.ifEmpty { null } ?: return null
    val path = if (folder.isEmpty() || file.startsWith("/")) file else "$folder/$file"
    return TopSheetFile(
        normalizedPath(path),
        entry.text("uuid")?.let(Uuid::parse)?.takeIf {
            it != Uuid.NIL
        },
        entry.text("name").orEmpty(),
    )
}

/**
 * Reads the schematic at [path] with what the project file beside it says, if there is one. Where the project has several
 * sheets at the top and this is one of them, the others come with it.
 */
fun loadSchematicProject(path: String, read: (path: String) -> ByteArray?): LoadedSchematic? {
    val projectPath = path.substringBeforeLast('.') + ".kicad_pro"
    val file = try {
        read(projectPath)?.let { Json.parse(it.decodeToString()) } as? Json.Object
    } catch (_: SyntaxError) {
        null
    }
    val project = schematicProject(projectPath, file ?: Json.Object(emptyMap()))
    val named = project.tops.find { it.file == normalizedPath(path) }
    val tops = when {
        named == null -> listOf(TopSheetFile(path))
        project.tops.size == 1 -> listOf(named.copy(id = null))
        else -> project.tops.filter { it === named || read(it.file) != null }
    }
    val loaded = loadSchematic(tops, project.settings, read) ?: return null
    return LoadedSchematic(loaded.schematic.rememberingReferences(), loaded.version, loaded.problems)
}
