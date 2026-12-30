package dittotrace.board.files

import dittotrace.board.Constraint
import dittotrace.board.ExtrudedModel
import dittotrace.board.FileModel
import dittotrace.board.Footprint
import dittotrace.board.FootprintVariant
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.ItemOrder
import dittotrace.board.ModelPlace
import dittotrace.board.Vector
import dittotrace.board.placed
import dittotrace.drawing.Color
import dittotrace.files.KicadFormat
import dittotrace.files.embeddedFiles
import dittotrace.files.flag
import dittotrace.files.id
import dittotrace.files.int
import dittotrace.files.properties
import dittotrace.files.text
import dittotrace.geometry.Transform
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.formatPlaces
import dittotrace.syntax.int
import dittotrace.syntax.list

internal val ATTRIBUTES = mapOf(
    Footprint.Attribute.BOARD_ONLY to "board_only",
    Footprint.Attribute.NOT_IN_POSITION_FILES to "exclude_from_pos_files",
    Footprint.Attribute.NOT_IN_BOM to "exclude_from_bom",
    Footprint.Attribute.NOT_IN_SIMULATION to "exclude_from_sim",
    Footprint.Attribute.WITHOUT_COURTYARD to "allow_missing_courtyard",
    Footprint.Attribute.NOT_FITTED to "dnp",
    Footprint.Attribute.ALLOWS_MASK_BRIDGES to "allow_soldermask_bridges",
)

/** Writes [footprint] as one of the board of [frame], or as one in a file of its own where that has none. */
internal fun SyntaxWriter.footprint(footprint: Footprint, frame: WriteFrame) = list("footprint") {
    string(footprint.source.toString())
    versionOfFootprint(frame)
    lockedFlag(footprint)
    if (footprint.isPlaced) flag("placed", true)
    layer(footprint.layer)
    if (frame.board != null) {
        id(footprint.id)
        if (frame.isOlder) place(footprint.transform) else transform(footprint.transform)
    }
    if (footprint.description.isNotEmpty()) text("descr", footprint.description)
    if (footprint.keywords.isNotEmpty()) text("tags", footprint.keywords)
    if (footprint.height != 0) lengths("height", footprint.height)
    for (field in footprint.fields) {
        list("property") {
            string(field.name)
            string(field.value)
            textBody(field.text, frame, field.isVisible)
        }
    }
    if (footprint.componentClasses.isNotEmpty()) {
        list("component_classes") { for (name in footprint.componentClasses) text("class", name) }
    }
    origin(footprint)
    overrides(footprint)
    attributes(footprint)
    padRules(footprint, frame)
    children(footprint, frame)
    for (name in footprint.variants.keys.sorted()) variant(footprint, name, footprint.variants.getValue(name))
    flag("embedded_fonts", footprint.embedded.hasFonts)
    embeddedFiles(footprint.embedded.files, withContent = frame.board == null)
    models(footprint)
    properties(footprint.properties)
}

private fun SyntaxWriter.padRules(footprint: Footprint, frame: WriteFrame) {
    footprint.stackup?.let { layers -> list("stackup") { for (layer in layers) layer(layer) } }
    if (footprint.privateLayers.isNotEmpty()) {
        list("private_layers") { for (layer in footprint.privateLayers) string(layer.fileName) }
    }
    if (footprint.isNetTie) list("net_tie_pad_groups") { footprint.netTies.forEach { string(it) } }
    if (frame.format < KicadFormat.KICAD_10) return
    flag("duplicate_pad_numbers_are_jumpers", footprint.sameNumbersAreJoined)
    if (footprint.jumpers.isNotEmpty()) {
        list("jumper_pad_groups") { for (group in footprint.jumpers) list("") { group.sorted().forEach { string(it) } } }
    }
}

private fun SyntaxWriter.origin(footprint: Footprint) {
    val origin = footprint.origin
    if (origin.filters.isNotEmpty()) {
        list("property") {
            word("ki_fp_filters")
            string(origin.filters)
        }
    }
    if (origin.path.steps.isNotEmpty()) text("path", origin.path.toString())
    if (origin.sheetName.isNotEmpty()) text("sheetname", origin.sheetName)
    if (origin.sheetFile.isNotEmpty()) text("sheetfile", origin.sheetFile)
    if (origin.units.isEmpty()) return
    list("units") {
        for (unit in origin.units) {
            list("unit") {
                text("name", unit.name)
                list("pins") { unit.pins.forEach { string(it) } }
            }
        }
    }
}

private fun SyntaxWriter.overrides(footprint: Footprint) {
    val overrides = footprint.overrides
    overrides.maskMargin?.let { lengths("solder_mask_margin", it) }
    overrides.pasteMargin?.let { lengths("solder_paste_margin", it) }
    overrides.pasteMarginRatio?.let { number("solder_paste_margin_ratio", it) }
    overrides.clearance?.let { lengths("clearance", it) }
    overrides.zoneJoin?.let { zoneJoin(it) }
}

private fun SyntaxWriter.place(transform: Transform) = list("at") {
    point(transform.offset)
    if (!transform.rotation.isZero) tenDigits(transform.rotation.degrees)
}

private fun SyntaxWriter.transform(transform: Transform) = list("transform") {
    place("translate", transform.offset)
    angle("rotate", transform.rotation)
    list("scale") {
        number(transform.scaleX)
        number(transform.scaleY)
    }
}

private fun SyntaxWriter.attributes(footprint: Footprint) {
    if (footprint.mounting == null && footprint.attributes.isEmpty()) return
    list("attr") {
        when (footprint.mounting) {
            Footprint.Mounting.SURFACE -> word("smd")
            Footprint.Mounting.THROUGH_HOLE -> word("through_hole")
            null -> {}
        }
        for ((attribute, name) in ATTRIBUTES) if (attribute in footprint) word(name)
    }
}

private fun SyntaxWriter.children(footprint: Footprint, frame: WriteFrame) {
    val nets = frame.board?.nets ?: dittotrace.board.Nets()
    val transform = footprint.transform
    for (item in footprint.drawings.sortedWith(ItemOrder.footprintDrawings(transform.rotation))) drawing(item, frame)
    for (point in footprint.points.sortedWith(ItemOrder.points(transform))) referencePoint(frame.places?.let(point::placed) ?: point)
    for (pad in footprint.pads.sortedWith(ItemOrder.pads)) pad(pad, frame)
    for (zone in footprint.zones.sortedWith(ItemOrder.zones(nets))) zone(frame.places?.let(zone::placed) ?: zone, frame)
    val items = if (footprint.groups.isEmpty()) emptyMap() else footprint.items.associateBy { it.id }
    for (group in footprint.groups.sortedWith(ItemOrder.byMemberLayers(items::get))) group(group)
    for (constraint in footprint.constraints.sortedWith(ItemOrder.byLayers)) constraint(constraint)
}

private fun SyntaxWriter.variant(footprint: Footprint, name: String, variant: FootprintVariant) = list("variant") {
    text("name", name)
    fun varied(word: String, value: Boolean?, attribute: Footprint.Attribute) {
        if (value != null && value != attribute in footprint) flag(word, value)
    }
    varied("dnp", variant.isNotFitted, Footprint.Attribute.NOT_FITTED)
    varied("exclude_from_bom", variant.isNotInBom, Footprint.Attribute.NOT_IN_BOM)
    varied("exclude_from_sim", variant.isNotInSimulation, Footprint.Attribute.NOT_IN_SIMULATION)
    varied("exclude_from_pos_files", variant.isNotInPositionFiles, Footprint.Attribute.NOT_IN_POSITION_FILES)
    for (field in variant.fields.keys.sorted()) {
        val value = variant.fields.getValue(field)
        if (value == footprint.field(field)?.value.orEmpty()) continue
        list("field") {
            text("name", field)
            text("value", value)
        }
    }
}

private fun SyntaxWriter.vector(name: String, vector: Vector) = list(name) {
    list("xyz") {
        number(vector.x)
        number(vector.y)
        number(vector.z)
    }
}

private fun SyntaxWriter.modelPlace(place: ModelPlace) {
    vector("offset", place.offset)
    vector("scale", place.scale)
    vector("rotate", place.rotation)
}

private fun SyntaxWriter.models(footprint: Footprint) {
    for (model in footprint.models.filterIsInstance<ExtrudedModel>()) if (model.height > 0) extrudedModel(model)
    for (model in footprint.models.filterIsInstance<FileModel>()) {
        if (model.path.isEmpty()) continue
        list("model") {
            string(model.path)
            if (!model.isShown) flag("hide", true)
            if (model.opacity != 1.0) list("opacity") { word(formatPlaces(model.opacity, OPACITY_PLACES)) }
            modelPlace(model.place)
        }
    }
}

private const val OPACITY_PLACES = 4

private fun SyntaxWriter.extrudedModel(model: ExtrudedModel) = list("model") {
    word("type", "extruded")
    id(model.id)
    flag("hide", !model.isShown)
    lengths("overall_height", model.height)
    lengths("body_pcb_gap", model.gap)
    when (val outline = model.outline) {
        ExtrudedModel.Outline.Automatic -> word("layer", "auto")
        ExtrudedModel.Outline.PadBox -> word("layer", "pad_bbox")
        is ExtrudedModel.Outline.OnLayer -> layer(outline.layer)
    }
    word("material", model.material.name.lowercase())
    if (model.color == Color.UNSPECIFIED) {
        word("color", "unspecified")
    } else {
        list("color") {
            number(model.color.red)
            number(model.color.green)
            number(model.color.blue)
            number(model.color.alpha)
        }
    }
    modelPlace(model.place)
}

/** Writes [group] with those of its members that [isKnown]. */
internal fun SyntaxWriter.group(group: Group, isKnown: (dittotrace.model.Uuid) -> Boolean = { true }) {
    val members = group.members.filter(isKnown)
    if (members.isEmpty()) return
    list("group") {
        string(group.name)
        id(group.id)
        lockedFlag(group)
        group.source?.let { text("lib_id", it.toString()) }
        list("members") { members.map { it.toString() }.sorted().forEach { string(it) } }
        properties(group.properties)
    }
}

internal fun SyntaxWriter.constraint(constraint: Constraint) {
    // KiCad knows no gap to a whole line or circle: they stay where they are there, without it.
    if (constraint.members.isEmpty() || constraint.isGap) return
    list("constraint") {
        word("type", constraint.kind.name.lowercase())
        id(constraint.id)
        list("members") {
            for (member in constraint.members) {
                list("member") {
                    string(member.id.toString())
                    word(member.anchor.name.lowercase())
                    if (member.anchor == Constraint.Anchor.VERTEX) int(member.index)
                }
            }
        }
        constraint.value?.let { number("value", if (constraint.kind.hasLength) it / UNITS_PER_MILLIMETRE else it) }
        if (!constraint.isDriving) flag("driving", false)
        properties(constraint.properties)
    }
}

/** The types of generators that are nothing without the items they made. */
private val EMPTY_IF_WITHOUT_ITEMS = setOf(Generator.TUNING_PATTERN, Generator.VIA_STACK)

internal fun SyntaxWriter.generator(generator: Generator, frame: WriteFrame) {
    if (generator.members.isEmpty() && generator.type in EMPTY_IF_WITHOUT_ITEMS) return
    list("generated") {
        id(generator.id)
        word("type", generator.type)
        text("name", generator.name)
        text("layer", generator.layer.fileName)
        lockedFlag(generator)
        for (key in generator.values.keys.sorted()) value(key, generator.values.getValue(key))
        if (generator.templates.isNotEmpty()) {
            list("templates") {
                for (template in generator.templates) {
                    list("template") {
                        text("name", template.name)
                        item(template.item, frame)
                    }
                }
            }
        }
        list("members") { generator.members.map { it.toString() }.sorted().forEach { string(it) } }
        properties(generator.properties)
    }
}

private fun SyntaxWriter.value(name: String, value: Generator.Value) {
    when (value) {
        is Generator.Number -> list(name) { tenDigits(value.value) }
        is Generator.Flag -> flag(name, value.value)
        is Generator.Place -> list(name) { place("xy", value.at) }
        is Generator.Path -> list(name) { outline(value.line) }
        is Generator.Text -> text(name, value.text)
        is Generator.Cells -> list(name) {
            list("cells") {
                for (cell in value.cells) {
                    list("ij") {
                        int(cell.x)
                        int(cell.y)
                    }
                }
            }
        }
    }
}
