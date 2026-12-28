package dittotrace.export

import dittotrace.board.fabrication.ExcellonFormat
import dittotrace.board.fabrication.PlacementColumn
import dittotrace.board.fabrication.PlacementLayout
import dittotrace.board.fabrication.StartPoint
import dittotrace.board.fabrication.ipc.IpcPurpose
import dittotrace.board.fabrication.ipc.IpcSection
import dittotrace.board.fabrication.pdf.BoardPdfOptions
import dittotrace.drawing.Paper
import dittotrace.files.Json
import dittotrace.model.Layer
import dittotrace.parts.AssemblyHouse
import dittotrace.parts.PartsColumn
import dittotrace.parts.PartsListOptions
import kotlin.enums.enumEntries

/** These settings as presets keep them. */
fun ExportSettings.toJson(): Json.Object = SETTINGS.fold(Json.Object(emptyMap())) { json, setting ->
    setting.write(this)?.let { json.with(setting.path, it) } ?: json
}

/**
 * Reads what [toJson] has made. What is not said is as in new settings. Null where something is there that is not known: files would
 * silently be made otherwise than the one who saved it wanted.
 */
fun ExportSettings.Companion.of(json: Json): ExportSettings? {
    if (json !is Json.Object || json.paths().any { it !in PATHS }) return null
    return try {
        SETTINGS.fold(ExportSettings()) { settings, setting -> json[setting.path]?.let { setting.read(settings, it) } ?: settings }
    } catch (_: NotRight) {
        null
    }
}

/** The paths of all that is no object. */
private fun Json.Object.paths(): List<String> = members.flatMap { (name, value) ->
    if (value is Json.Object) value.paths().map { "$name.$it" } else listOf(name)
}

/** A text that says nothing that a setting can be. */
private class NotRight : Exception()

/** One setting. It is not written where it means nothing beside the others. */
private class Setting(val path: String, val write: (ExportSettings) -> Json?, val read: (ExportSettings, Json) -> ExportSettings)

private class Form<T>(val write: (T) -> Json, val read: (Json) -> T) {
    fun orNull(): Form<T?> = Form({ if (it == null) Json.Null else write(it) }, { if (it == Json.Null) null else read(it) })

    fun list(): Form<List<T>> = Form({ Json.Array(it.map(write)) }, { json -> (json as? Json.Array ?: throw NotRight()).items.map(read) })

    /** This for values that another type stands for. */
    fun <U> to(write: (U) -> T, read: (T) -> U): Form<U> = Form({ this.write(write(it)) }, { read(this.read(it)) })
}

private val FLAG = Form(Json::Flag) { (it as? Json.Flag ?: throw NotRight()).value }
private val TEXT = Form(Json::Text) { (it as? Json.Text ?: throw NotRight()).value }

private fun whole(range: IntRange) =
    Form(Json::of) { json -> (json as? Json.Number)?.text?.toIntOrNull()?.takeIf { it in range } ?: throw NotRight() }

private inline fun <reified T : Enum<T>> choice(): Form<T> {
    val byWord = enumEntries<T>().associateBy { it.name.lowercase().replace('_', ' ') }
    return TEXT.to({ value -> byWord.entries.first { it.value == value }.key }, { byWord[it] ?: throw NotRight() })
}

/** Choices in the order in which they are declared, as sets are the same in any. */
private inline fun <reified T : Enum<T>> choices(): Form<Set<T>> = choice<T>().list().to({ it.sorted() }, { it.toSet() })

/** Settings that belong together: how to get at them, and how to change them. There are none where [get] finds null. */
private class Group<T : Any>(val get: (ExportSettings) -> T?, val set: (ExportSettings, T) -> ExportSettings) {
    fun <U : Any> part(get: (T) -> U?, set: T.(U) -> T): Group<U> = Group(
        { all -> this.get(all)?.let(get) },
        { all, value -> this.get(all)?.let { this.set(all, it.set(value)) } ?: all },
    )

    fun <U> setting(path: String, form: Form<U>, get: (T) -> U, set: T.(U) -> T): Setting = Setting(
        path,
        { all -> this.get(all)?.let { form.write(get(it)) } },
        { all, json ->
            val value = form.read(json)
            this.get(all)?.let { this.set(all, it.set(value)) } ?: all
        },
    )

    fun flag(path: String, get: (T) -> Boolean, set: T.(Boolean) -> T): Setting = setting(path, FLAG, get, set)
}

private val HOUSE = TEXT.to<AssemblyHouse>({ it.name }, { name -> AssemblyHouse.ALL.find { it.name == name } ?: throw NotRight() })
private val LAYER = TEXT.to<Layer>({ it.fileName }, { name -> Layer.ofFileName(name).takeIf { it != Layer.UNDEFINED } ?: throw NotRight() })
private val PAPER = TEXT.to<Paper.Size>({ it.label }, { Paper.Size.of(it) ?: throw NotRight() })
private val DECIMALS = whole(5..6)

/** An object with [members], which has to have all of them and no others. */
private class Members(json: Json, private val members: List<String>) {
    private val found = (json as? Json.Object)?.members?.takeIf { it.keys == members.toSet() } ?: throw NotRight()

    operator fun <T> get(name: String, form: Form<T>): T = form.read(found.getValue(name))
}

private val PARTS_COLUMN = Form<PartsColumn>(
    { column ->
        Json.Object(
            mapOf(
                "field" to Json.Text(column.name),
                "title" to Json.Text(column.title),
                "shown" to Json.Flag(column.isShown),
                "grouping" to Json.Flag(column.isGrouping),
                "other fields" to TEXT.list().write(column.otherNames),
                "without library" to Json.Flag(column.isWithoutLibrary),
            ),
        )
    },
    { json ->
        Members(json, listOf("field", "title", "shown", "grouping", "other fields", "without library")).run {
            PartsColumn(
                get("field", TEXT),
                get("title", TEXT),
                get("shown", FLAG),
                get("grouping", FLAG),
                get("other fields", TEXT.list()),
                get("without library", FLAG),
            )
        }
    },
)

private val PLACEMENT_COLUMN = Form<Pair<PlacementColumn, String>>(
    { (column, title) -> Json.Object(mapOf("shows" to choice<PlacementColumn>().write(column), "title" to Json.Text(title))) },
    { json -> Members(json, listOf("shows", "title")).run { get("shows", choice<PlacementColumn>()) to get("title", TEXT) } },
)

/** Every setting there is. One that is new has to mean, where a preset does not say it, what the program did before. */
private val SETTINGS: List<Setting> = buildList {
    val all = Group({ it }, { _, new -> new })
    add(all.setting("files", choices<ExportKind>(), { it.files }, { copy(files = it) }))
    add(all.setting("house", HOUSE.orNull(), { it.house }, { copy(house = it) }))
    add(all.setting("start", choice<StartPoint>(), { it.start }, { copy(start = it) }))
    add(all.setting("layers", choices<LayerKind>(), { it.layers }, { copy(layers = it) }))
    add(all.flag("folders", { it.hasFolders }, { copy(hasFolders = it) }))
    addGerbers(all)
    addDrills(all)
    addIpc(all)
    add(
        all.flag("test net list.unconnected pads", {
            it.testNetlist.hasUnconnected
        }) { copy(testNetlist = testNetlist.copy(hasUnconnected = it)) },
    )
    addParts(all)
    addPlacement(all)
    addDrawings(all)
    addModel(all)
}

private val PATHS = SETTINGS.mapTo(HashSet()) { it.path }

private fun MutableList<Setting>.addGerbers(all: Group<ExportSettings>) {
    val gerbers = all.part({ it.gerbers }, { copy(gerbers = it) })
    add(gerbers.flag("gerbers.protel endings", { it.hasOldExtensions }, { copy(hasOldExtensions = it) }))
    add(gerbers.flag("gerbers.job file", { it.hasJobFile }, { copy(hasJobFile = it) }))
    add(gerbers.setting("gerbers.on all layers", LAYER.list(), { it.onAllLayers }, { copy(onAllLayers = it) }))
    val plot = gerbers.part({ it.plot }, { copy(plot = it) })
    add(plot.flag("gerbers.references", { it.showsReferences }, { copy(showsReferences = it) }))
    add(plot.flag("gerbers.values", { it.showsValues }, { copy(showsValues = it) }))
    add(plot.flag("gerbers.footprint texts", { it.showsFootprintTexts }, { copy(showsFootprintTexts = it) }))
    add(plot.flag("gerbers.print off openings", { it.keepsSilkOffOpenings }, { copy(keepsSilkOffOpenings = it) }))
    val format = plot.part({ it.format }, { copy(format = it) })
    add(format.flag("gerbers.x2", { it.isExtended }, { copy(isExtended = it) }))
    add(format.flag("gerbers.nets", { it.hasNets }, { copy(hasNets = it) }))
    add(format.flag("gerbers.macros", { it.hasMacros }, { copy(hasMacros = it) }))
    add(format.setting("gerbers.decimals", DECIMALS, { it.decimals }, { copy(decimals = it) }))
    val unfitted = plot.part({ it.unfitted }, { copy(unfitted = it) })
    add(unfitted.flag("gerbers.unfitted.hidden", { it.isHidden }, { copy(isHidden = it) }))
    add(unfitted.flag("gerbers.unfitted.outlined", { it.isOutlined }, { copy(isOutlined = it) }))
    add(unfitted.flag("gerbers.unfitted.crossed out", { it.isCrossedOut }, { copy(isCrossedOut = it) }))
}

private fun MutableList<Setting>.addDrills(all: Group<ExportSettings>) {
    val drills = all.part({ it.drills }, { copy(drills = it) })
    // Before what is set for Excellon files, of which there is nothing where the files are Gerber files.
    add(drills.flag("drills.excellon", { it.excellon != null }) { copy(excellon = if (it) excellon ?: ExcellonFormat() else null) })
    add(drills.setting("drills.gerber decimals", DECIMALS, { it.gerberDecimals }, { copy(gerberDecimals = it) }))
    add(drills.flag("drills.masked vias", { it.listsMaskedVias }, { copy(listsMaskedVias = it) }))
    add(drills.flag("drills.map", { it.hasMap }, { copy(hasMap = it) }))
    add(drills.flag("drills.report", { it.hasReport }, { copy(hasReport = it) }))
    val excellon = drills.part({ it.excellon }, { copy(excellon = it) })
    add(excellon.flag("drills.metric", { it.isMetric }, { copy(isMetric = it) }))
    add(excellon.setting("drills.zeros", choice<ExcellonFormat.Zeros>(), { it.zeros }, { copy(zeros = it) }))
    add(excellon.flag("drills.mirrored", { it.isMirrored }, { copy(isMirrored = it) }))
    add(excellon.flag("drills.minimal", { it.isMinimal }, { copy(isMinimal = it) }))
    add(excellon.flag("drills.bare with plated", { it.isMerged }, { copy(isMerged = it) }))
    add(excellon.flag("drills.milled slots", { it.millsSlots }, { copy(millsSlots = it) }))
}

private fun MutableList<Setting>.addIpc(all: Group<ExportSettings>) {
    val ipc = all.part({ it.ipc }, { copy(ipc = it) })
    add(ipc.setting("ipc-2581.purpose", choice<IpcPurpose>(), { it.purpose }, { copy(purpose = it) }))
    add(ipc.setting("ipc-2581.sections", choices<IpcSection>().orNull(), { it.sections }, { copy(sections = it) }))
    add(ipc.flag("ipc-2581.revision b", { it.isRevisionB }, { copy(isRevisionB = it) }))
    add(ipc.flag("ipc-2581.metric", { it.isMetric }, { copy(isMetric = it) }))
    add(ipc.setting("ipc-2581.decimals", whole(0..9), { it.decimals }, { copy(decimals = it) }))
    add(ipc.flag("ipc-2581.hidden nets", { it.hidesNetNames }, { copy(hidesNetNames = it) }))
    add(ipc.flag("ipc-2581.hidden references", { it.hidesReferences }, { copy(hidesReferences = it) }))
    add(ipc.setting("ipc-2581.list revision", TEXT, { it.listRevision }, { copy(listRevision = it) }))
    val fields = ipc.part({ it.partFields }, { copy(partFields = it) })
    add(fields.setting("ipc-2581.fields.number", TEXT, { it.number }, { copy(number = it) }))
    add(fields.setting("ipc-2581.fields.manufacturer", TEXT, { it.manufacturer }, { copy(manufacturer = it) }))
    add(fields.setting("ipc-2581.fields.manufacturer number", TEXT, { it.manufacturerNumber }, { copy(manufacturerNumber = it) }))
    add(fields.setting("ipc-2581.fields.distributor", TEXT, { it.distributor }, { copy(distributor = it) }))
    add(fields.setting("ipc-2581.fields.distributor number", TEXT, { it.distributorNumber }, { copy(distributorNumber = it) }))
}

private fun MutableList<Setting>.addParts(all: Group<ExportSettings>) {
    val table = all.part({ it.parts }, { copy(parts = it) })
    add(table.flag("parts list.workbook", { it.isWorkbook }, { copy(isWorkbook = it) }))
    val list = table.part({ it.options }, { copy(options = it) })
    add(list.setting("parts list.columns", PARTS_COLUMN.list(), { it.columns }, { copy(columns = it) }))
    add(list.setting("parts list.sorted by", TEXT, { it.sortedBy }, { copy(sortedBy = it) }))
    add(list.flag("parts list.ascending", { it.isAscending }, { copy(isAscending = it) }))
    add(list.setting("parts list.filter", TEXT, { it.filter }, { copy(filter = it) }))
    add(list.setting("parts list.filter for", choice<PartsListOptions.FilterScope>(), { it.filterScope }, { copy(filterScope = it) }))
    add(list.flag("parts list.grouped", { it.isGrouped }, { copy(isGrouped = it) }))
    add(list.flag("parts list.without unfitted", { it.withoutUnfitted }, { copy(withoutUnfitted = it) }))
    add(list.flag("parts list.with excluded", { it.withExcluded }, { copy(withExcluded = it) }))
    add(list.setting("parts list.telling column", TEXT.orNull(), { it.tellingColumn }, { copy(tellingColumn = it) }))
    val most = whole(1..Int.MAX_VALUE).orNull()
    add(
        list.setting("parts list.most on line", most, { o -> o.mostOnLine.takeIf { it != Int.MAX_VALUE } }) {
            copy(
                mostOnLine =
                it ?: Int.MAX_VALUE,
            )
        },
    )
    val format = table.part({ it.format }, { copy(format = it) })
    add(format.setting("parts list.text.column mark", TEXT, { it.columnMark }, { copy(columnMark = it) }))
    add(format.setting("parts list.text.quote", TEXT, { it.quote }, { copy(quote = it) }))
    add(format.setting("parts list.text.reference mark", TEXT, { it.referenceMark }, { copy(referenceMark = it) }))
    add(format.setting("parts list.text.range mark", TEXT, { it.rangeMark }, { copy(rangeMark = it) }))
    add(format.flag("parts list.text.tabs", { it.keepsTabs }, { copy(keepsTabs = it) }))
    add(format.flag("parts list.text.line breaks", { it.keepsLineBreaks }, { copy(keepsLineBreaks = it) }))
    add(format.flag("parts list.text.byte order mark", { it.hasByteOrderMark }, { copy(hasByteOrderMark = it) }))
}

private fun MutableList<Setting>.addPlacement(all: Group<ExportSettings>) {
    val placement = all.part({ it.placement }, { copy(placement = it) })
    add(placement.flag("placement.table", { it.isTable }, { copy(isTable = it) }))
    add(placement.flag("placement.metric", { it.isMetric }, { copy(isMetric = it) }))
    add(placement.flag("placement.back from behind", { it.isBackSeenFromBehind }, { copy(isBackSeenFromBehind = it) }))
    add(placement.flag("placement.back turned from behind", { it.isBackTurnedFromBehind }, { copy(isBackTurnedFromBehind = it) }))
    add(placement.flag("placement.middle of pads", { it.isAtMiddleOfPads }, { copy(isAtMiddleOfPads = it) }))
    add(placement.setting("placement.number fields", TEXT.list(), { it.numberFields }, { copy(numberFields = it) }))
    val choice = placement.part({ it.choice }, { copy(choice = it) })
    add(choice.flag("placement.front", { it.hasFront }, { copy(hasFront = it) }))
    add(choice.flag("placement.back", { it.hasBack }, { copy(hasBack = it) }))
    add(choice.flag("placement.only surface", { it.onlySurface }, { copy(onlySurface = it) }))
    add(choice.flag("placement.without holes", { it.withoutHoles }, { copy(withoutHoles = it) }))
    add(choice.flag("placement.without unfitted", { it.withoutUnfitted }, { copy(withoutUnfitted = it) }))
    add(choice.flag("placement.without unlisted", { it.withoutUnlisted }, { copy(withoutUnlisted = it) }))
    val layout: Group<PlacementLayout> = placement.part({ it.layout }, { copy(layout = it) })
    add(layout.setting("placement.columns", PLACEMENT_COLUMN.list(), { it.columns }, { copy(columns = it) }))
    add(layout.setting("placement.front word", TEXT, { it.front }, { copy(front = it) }))
    add(layout.setting("placement.back word", TEXT, { it.back }, { copy(back = it) }))
    add(all.flag("placement.outlines", { it.hasPartOutlines }, { copy(hasPartOutlines = it) }))
}

private fun MutableList<Setting>.addDrawings(all: Group<ExportSettings>) {
    val drawing = all.part({ it.drawing }, { copy(drawing = it) })
    add(drawing.flag("drawing for making.holes", { it.hasHoles }, { copy(hasHoles = it) }))
    add(drawing.flag("drawing for making.stack", { it.hasStack }, { copy(hasStack = it) }))
    add(drawing.flag("drawing for making.drawing sheet", { it.hasDrawingSheet }, { copy(hasDrawingSheet = it) }))
    val pdf = all.part({ it.pdf }, { copy(pdf = it) })
    add(pdf.flag("pdf.colored", { it.isColored }, { copy(isColored = it) }))
    add(pdf.flag("pdf.drawing sheet", { it.hasDrawingSheet }, { copy(hasDrawingSheet = it) }))
    add(pdf.flag("pdf.paper color", { it.hasPaperColor }, { copy(hasPaperColor = it) }))
    add(pdf.setting("pdf.paper", PAPER.orNull(), { it.paper }, { copy(paper = it) }))
    add(pdf.flag("pdf.back from behind", { it.mirrorsBack }, { copy(mirrorsBack = it) }))
    add(pdf.flag("pdf.fills paper", { it.fillsPaper }, { copy(fillsPaper = it) }))
    add(pdf.setting("pdf.holes", choice<BoardPdfOptions.HoleMarks>(), { it.holes }, { copy(holes = it) }))
}

private fun MutableList<Setting>.addModel(all: Group<ExportSettings>) {
    val model = all.part({ it.model }, { copy(model = it) })
    add(model.flag("model.parts", { it.hasParts }, { copy(hasParts = it) }))
    add(model.flag("model.unfitted", { it.hasUnfitted }, { copy(hasUnfitted = it) }))
    add(model.flag("model.unspecified", { it.hasUnspecified }, { copy(hasUnspecified = it) }))
    add(model.flag("model.via holes", { it.hasViaHoles }, { copy(hasViaHoles = it) }))
    add(model.flag("model.print", { it.hasPrint }, { copy(hasPrint = it) }))
    add(model.flag("model.mask", { it.hasMask }, { copy(hasMask = it) }))
    val copper = model.part({ it.copper }, { copy(copper = it) })
    add(copper.flag("model.copper.tracks", { it.tracks }, { copy(tracks = it) }))
    add(copper.flag("model.copper.pads", { it.pads }, { copy(pads = it) }))
    add(copper.flag("model.copper.zones", { it.zones }, { copy(zones = it) }))
    add(copper.flag("model.copper.inner", { it.inner }, { copy(inner = it) }))
}
