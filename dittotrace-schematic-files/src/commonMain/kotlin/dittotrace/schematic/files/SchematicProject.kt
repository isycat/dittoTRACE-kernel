package dittotrace.schematic.files

import dittotrace.files.Json
import dittotrace.files.netClasses
import dittotrace.files.toJson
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
import dittotrace.syntax.formatNumber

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

/** This `.kicad_pro` file of the project at [path] with [settings] in it. What says the same as before stays as it is written. */
fun Json.Object.withSchematicSettings(path: String, settings: SchematicSettings): Json.Object {
    val before = schematicProject(path, this).settings
    var file = this
    fun <T> put(name: String, old: T, new: T, json: (T) -> Json) {
        if (new != old) file = file.with(name, json(new))
    }
    put("text_variables", before.variables, settings.variables) { all -> Json.Object(all.mapValues { Json.Text(it.value) }) }
    put("net_settings", before.netClasses, settings.netClasses) { it.toJson() }
    put("schematic.drawing.field_names", before.fieldNames, settings.fieldNames) { names -> fieldNames(names) }
    put("schematic.subpart_id_separator", before.unitSeparator, settings.unitSeparator) { Json.of(it.firstOrNull()?.code ?: 0) }
    put("schematic.subpart_first_id", before.firstUnit, settings.firstUnit) { Json.of(it.code) }
    put("schematic.variants", before.variants, settings.variants) { variants ->
        Json.Array(variants.map { (name, about) -> Json.Object(mapOf("name" to Json.Text(name), "description" to Json.Text(about))) })
    }
    put("schematic.annotation.reused_sheet_suffixes", before.usesReferenceSuffixes, settings.usesReferenceSuffixes, Json::Flag)
    put("schematic.bus_aliases", before.busAliases, settings.busAliases) { aliases ->
        aliases?.let { all -> Json.Object(all.associate { it.name to Json.Array(it.members.map(Json::Text)) }) } ?: Json.Null
    }
    val (old, new) = before.numbering to settings.numbering
    put("schematic.annotation.sort_order", old.order, new.order) { Json.of(it.ordinal) }
    put("schematic.annotation.method", old.start, new.start) { Json.of(it.ordinal) }
    put("schematic.annotate_start_num", old.first, new.first, Json::of)
    put("schematic.reuse_designators", old.reuses, new.reuses, Json::Flag)
    put("schematic.used_designators", old.used, new.used) { Json.Text(it.toString()) }
    val (oldPages, pages) = before.pageReferences to settings.pageReferences
    put("schematic.drawing.intersheets_ref_prefix", oldPages.prefix, pages.prefix, Json::Text)
    put("schematic.drawing.intersheets_ref_suffix", oldPages.suffix, pages.suffix, Json::Text)
    put("schematic.drawing.intersheets_ref_own_page", oldPages.hasOwnPage, pages.hasOwnPage, Json::Flag)
    put("schematic.drawing.intersheets_ref_short", oldPages.isShort, pages.isShort, Json::Flag)
    val (oldStyle, style) = before.style to settings.style
    fun length(units: Int) = decimal(units / MIL.toDouble())
    fun scale(value: Double) = Json.of(DrawingStyle.SCALES.indexOf(value))
    put("schematic.drawing.default_line_thickness", oldStyle.lineWidth, style.lineWidth, ::length)
    put("schematic.drawing.text_offset_ratio", oldStyle.textOffset, style.textOffset, ::decimal)
    put("schematic.drawing.label_size_ratio", oldStyle.labelMargin, style.labelMargin, ::decimal)
    put("schematic.drawing.pin_symbol_size", oldStyle.pinMarkSize, style.pinMarkSize, ::length)
    put("schematic.drawing.junction_size_choice", oldStyle.junctionScale, style.junctionScale, ::scale)
    put("schematic.drawing.hop_over_size_choice", oldStyle.hopScale, style.hopScale, ::scale)
    put("schematic.drawing.show_dnp_markers", oldStyle.marksNotFitted, style.marksNotFitted, Json::Flag)
    put("schematic.drawing.dashed_lines_dash_length_ratio", oldStyle.dash, style.dash, ::decimal)
    put("schematic.drawing.dashed_lines_gap_length_ratio", oldStyle.gap, style.gap, ::decimal)
    return file
}

/** The names of fields, where those that stay keep what else is said of them. */
private fun Json.Object.fieldNames(names: List<String>): Json {
    val known = list("schematic.drawing.field_names").filterIsInstance<Json.Object>().associateBy { it.text("name") }
    return Json.Array(
        names.map { name ->
            known[name] ?: Json.Object(mapOf("name" to Json.Text(name), "url" to Json.Flag(false), "visible" to Json.Flag(false)))
        },
    )
}

private fun decimal(value: Double) = Json.Number(formatNumber(value).let { if ('.' in it || 'e' in it) it else "$it.0" })

/** Reads the schematic at [path] with what the project file beside it says, if there is one. */
fun loadSchematicProject(path: String, read: (path: String) -> ByteArray?): LoadedSchematic? =
    loadSchematicProject(path, path.substringBeforeLast('.') + ".kicad_pro", read)

/**
 * Reads the schematic at [path] with what the project file at [projectPath] says, if there is one. Where the project has several
 * sheets at the top and this is one of them, the others come with it.
 */
fun loadSchematicProject(path: String, projectPath: String, read: (path: String) -> ByteArray?): LoadedSchematic? {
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
