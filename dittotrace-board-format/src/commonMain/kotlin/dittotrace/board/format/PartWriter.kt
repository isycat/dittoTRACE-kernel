package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.FootprintVariant
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.SchematicOrigin
import dittotrace.drawing.format.LINE
import dittotrace.drawing.format.notes
import dittotrace.geometry.Transform
import dittotrace.model.NATURAL_ORDER
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.cleaned
import dittotrace.yaml.flag
import dittotrace.yaml.write

/** The type that a pin with a net has where the file does not say it. */
internal const val USUAL_PIN_TYPE = "passive"

/** Writes the parts of a board, each with the name of its file on the [shelves]. */
internal class PartWriter(
    private val board: Board,
    private val shelves: BoardShelves,
    private val boardName: String,
    private val named: Set<Uuid>,
    private val changes: OwnChanges,
) {
    private val shelf = shelves.footprints
    private val place = LineValues(PlaceForm)
    private val look = LineValues(PartTextForm)
    private val usualLook = LineValues(PartTextForm)
    private val copperLayers = board.layers.copperCount

    /** The parts in the order of the file. */
    val parts: List<Footprint> = board.all<Footprint>().sortedWith(ORDER)

    /** The sheets that parts come from, each with the name that the first of its parts gives, and the file if the project does not know it. */
    private val sheets: Map<UuidPath, SchematicOrigin> = parts.map { it.origin }.filter { it.path.steps.isNotEmpty() }
        .groupBy { it.sheet }
        .mapValues { (path, parts) -> parts.first().let { if (path in shelves.sheets) it.copy(sheetFile = "") else it } }
        .filterValues { it.sheetName.isNotEmpty() || it.sheetFile.isNotEmpty() }

    /** The symbols that more than one part is for, which then need ids of their own. */
    private val shared: Set<UuidPath> = parts.groupingBy { it.origin.path }.eachCount().filterValues { it > 1 }.keys

    fun write(writer: YamlWriter) {
        writer.list("sheets", sheets.keys.sorted()) { path ->
            val sheet = sheets.getValue(path)
            item {
                text("sheet", sheet.sheetName)
                text("path", path.toString().ifEmpty { "/" })
                if (sheet.sheetFile.isNotEmpty()) text("file", sheet.sheetFile)
            }
        }
        writer.list("parts", parts) { item { part(it) } }
    }

    private fun YamlWriter.part(part: Footprint) {
        val name = shelf.nameOf(boardName, part)
        val file = checkNotNull(shelf.find(name))
        val seen = part.fromFront(copperLayers)
        text("part", part.reference)
        origin(part)
        text("footprint", name)
        line("at") { write(placeOf(part)) }
        if (Footprint.Attribute.NOT_FITTED in part) flag("not fitted", true)
        texts("leaves out", LEFT_OUT.filterValues { it in part }.keys)
        texts("classes", part.componentClasses)
        OverrideForm.of(part.overrides).let { if (!it.isEmpty) line("own rules") { write(it) } }
        section("fields") {
            for (field in part.fields) {
                val isUsual = field.name in KNOWN_FIELDS && field.value.isEmpty()
                if (field.name != FootprintField.REFERENCE && !isUsual) text(field.name, field.value)
            }
        }
        val level = levelAngle(part.transform.rotation, part.isOnBack)
        section("texts") { for (field in seen.fields) text(field, file.usualField(field.name, level)) }
        section("variants") { for (key in part.variants.keys.sorted()) section(key) { variant(part.variants.getValue(key)) } }
        pads(seen, file)
        copper(seen)
        changes.parts[part.id]?.let { (then, now) -> was(then, now) }
        notes(part.properties)
    }

    private fun YamlWriter.origin(part: Footprint) {
        val origin = part.origin
        val hasSymbol = origin.path.steps.isNotEmpty()
        if (hasSymbol) text("symbol", origin.path.toString())
        if (!hasSymbol || part.id in named || origin.path in shared) line("id") { id(part.id) }
        val sheet = sheets[origin.sheet].takeIf { hasSymbol }
        if (origin.sheetName != sheet?.sheetName.orEmpty()) text("sheet", origin.sheetName)
        val isKnown = hasSymbol && origin.sheet in shelves.sheets
        if (!isKnown && origin.sheetFile != sheet?.sheetFile.orEmpty()) text("sheet file", origin.sheetFile)
        if (origin.filters.isNotEmpty()) text("suits", origin.filters)
        section("units") {
            for ((name, units) in origin.units.groupBy { it.name }) texts(name, units.flatMap { it.pins }, isKeptEmpty = true)
        }
    }

    private fun placeOf(part: Footprint): LineValues {
        val transform = part.transform
        place.clear()
        place[PlaceForm.at] = transform.offset
        place.say(PlaceForm.angle, transform.rotation.cleaned(), Transform().rotation)
        place.say(PlaceForm.isOnBack, part.isOnBack)
        if (transform.scaleX != 1.0 || transform.scaleY != 1.0) place[PlaceForm.scale] = transform.scaleX to transform.scaleY
        place.say(PlaceForm.isLocked, part.isLocked)
        place.say(PlaceForm.isPlaced, part.isPlaced)
        return place
    }

    /** Writes where the text of [field] stands, unless that is as [usual]. */
    private fun YamlWriter.text(field: FootprintField, usual: FootprintField) {
        val text = field.text
        look.set(PartTextForm, text, text.id.takeIf { it in named })
        look.say(PartTextForm.isHidden, !field.isVisible)
        usualLook.set(PartTextForm, usual.text, null)
        usualLook.say(PartTextForm.isHidden, !usual.isVisible)
        val face = text.content.format.face
        val hasMore = face != null || text.content.link.isNotEmpty() || text.properties.isNotEmpty()
        val isPlain = text.content.link.isEmpty() && text.properties.isEmpty() && face == usual.text.content.format.face
        if (isPlain && look.saysSameAs(usualLook)) return
        if (!hasMore) return line(field.name) { write(look) }
        section(field.name) {
            line(LINE) { write(look) }
            if (face != null) text("font", face)
            if (text.content.link.isNotEmpty()) text("link", text.content.link)
            notes(text.properties)
        }
    }

    private fun YamlWriter.variant(variant: FootprintVariant) {
        variant.isNotFitted?.let { flag("not fitted", it) }
        variant.isNotInBom?.let { flag("not in parts list", it) }
        variant.isNotInSimulation?.let { flag("not in simulation", it) }
        variant.isNotInPositionFiles?.let { flag("not in placement", it) }
        section("fields") { for (key in variant.fields.keys.sorted()) text(key, variant.fields.getValue(key)) }
    }

    /** Writes the nets of the pads by their numbers, and more of them where the pin of the symbol is not a plain one. */
    private fun YamlWriter.pads(part: Footprint, file: FootprintFile) = section("pads") {
        val byNumber = part.pads.groupBy { it.number }
        for (number in file.padsByNumber.keys) {
            val pads = BoardOrder.pads.sorted(byNumber[number].orEmpty())
            val first = pads.firstOrNull() ?: continue
            when {
                pads.any { !it.hasSamePin(first) } -> section(number) { for (pad in pads) item { pin(pad, isWhole = true) } }
                first.net == Nets.NONE && first.pinName.isEmpty() && first.pinType.isEmpty() -> {}
                first.net != Nets.NONE && first.pinName.isEmpty() && first.pinType == USUAL_PIN_TYPE -> text(
                    number,
                    board.nets.name(first.net),
                )
                else -> section(number) { pin(first, isWhole = first.net == Nets.NONE) }
            }
        }
    }

    private fun Pad.hasSamePin(other: Pad) = net == other.net && pinName == other.pinName && pinType == other.pinType

    private fun YamlWriter.pin(pad: Pad, isWhole: Boolean) {
        if (pad.net != Nets.NONE || isWhole) text("net", board.nets.name(pad.net))
        if (pad.pinName.isNotEmpty()) text("pin", pad.pinName)
        if (pad.pinType != USUAL_PIN_TYPE) text("type", pad.pinType)
    }

    /** Writes the nets of the copper of a part that is no pad, in the order of its file. */
    private fun YamlWriter.copper(part: Footprint) {
        val nets = part.otherCopper().map { it.net }
        if (nets.any { it != Nets.NONE }) texts("copper", nets.map(board.nets::name))
    }

    companion object {
        /** The order of the parts of a board. */
        val ORDER = compareBy<Footprint, String>(NATURAL_ORDER) { it.reference }.thenBy { it.origin.path }.thenBy { it.at }.thenBy { it.id }
    }
}

/** The fields that every part has. */
internal val KNOWN_FIELDS =
    listOf(FootprintField.REFERENCE, FootprintField.VALUE, FootprintField.DATASHEET, FootprintField.DESCRIPTION)

/** The way to the sheet that the symbol is on. */
internal val SchematicOrigin.sheet: UuidPath get() = UuidPath(path.steps.dropLast(1))
