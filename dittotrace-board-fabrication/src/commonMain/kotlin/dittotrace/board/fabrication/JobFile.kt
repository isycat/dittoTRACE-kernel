package dittotrace.board.fabrication

import dittotrace.board.BoardShape
import dittotrace.board.Pad
import dittotrace.board.StackLayer
import dittotrace.board.StackSheet
import dittotrace.board.Stackup
import dittotrace.board.Track
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.Color
import dittotrace.files.Json
import dittotrace.files.format
import dittotrace.geometry.Box
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.syntax.formatNumber
import dittotrace.syntax.formatPlaces

/** The file that says of the Gerber files of a board what each is for, and what the board is made of. */
internal class JobFile(private val book: RuleBook, private val stamp: ExportStamp) {
    private val facts = book.facts
    private val board = facts.board
    private val items = ArrayList<PlacedItem>().also { all -> facts.view.forEach { all += it } }

    fun text(files: List<Pair<Layer, String>>): String = members(
        "Header" to members(
            "GenerationSoftware" to members(
                "Vendor" to Json.Text(stamp.vendor),
                "Application" to Json.Text(stamp.application),
                "Version" to Json.Text(stamp.version),
            ),
            "CreationDate" to Json.Text(stamp.time),
        ),
        "GeneralSpecs" to generalSpecs(),
        "DesignRules" to designRules(),
        "FilesAttributes" to Json.Array(files.mapNotNull { (layer, name) -> file(layer, name) }),
        "MaterialStackup" to materials(),
    ).format(isSorted = false) + "\n"

    /** An object of these [entries], without those that have no value. */
    private fun members(vararg entries: Pair<String, Json?>): Json.Object {
        val given = LinkedHashMap<String, Json>()
        for ((name, value) in entries) if (value != null) given[name] = value
        return Json.Object(given)
    }

    private fun length(value: Int): Json {
        val digits = formatPlaces(value / NANOMETRES, PLACES).trimEnd('0')
        return Json.Number(if (digits.endsWith('.')) digits + "0" else digits)
    }

    private fun flag(isSet: Boolean) = if (isSet) Json.Flag(true) else null

    private fun generalSpecs(): Json {
        val project = ProjectId(facts)
        val edges = items.filter { (it.item as? BoardShape)?.layer == Layer.EDGE_CUTS }
        val outline = edges.fold(Box.EMPTY) { box, item -> box.merged(item.box) }
        val pads = items.filterIsInstance<FootprintItem>().flatMap { it.item.pads }
        val stackup = board.stackup
        val edge = stackup.edgeConnector
        return members(
            "ProjectId" to members(
                "Name" to Json.Text(project.name),
                "GUID" to Json.Text(project.guid),
                "Revision" to Json.Text(project.revision.ifEmpty { "rev?" }),
            ),
            "Size" to members(
                "X" to length(if (outline.isEmpty) 0 else outline.width.toInt()),
                "Y" to length(if (outline.isEmpty) 0 else outline.height.toInt()),
            ),
            "LayerNumber" to Json.of(board.layers.copperCount),
            "BoardThickness" to length(board.setup.thickness),
            "Finish" to stackup.finish.takeIf { it.isNotEmpty() }?.let(Json::Text),
            "ImpedanceControlled" to flag(stackup.hasDielectricConstraints),
            "Castellated" to flag(pads.any { it.role == Pad.Role.CASTELLATED }),
            "Press-fit" to flag(pads.any { it.role == Pad.Role.PRESS_FIT }),
            "EdgePlating" to flag(stackup.hasEdgePlating),
            "EdgeConnector" to flag(edge != Stackup.EdgeConnector.NONE),
            "EdgeConnectorBevelled" to
                if (edge == Stackup.EdgeConnector.NONE) null else Json.Flag(edge == Stackup.EdgeConnector.BEVELLED),
        )
    }

    /** The least of something on the outer and on the inner layers; null where there is none. */
    private class Least(var outer: Int? = null, var inner: Int? = null) {
        fun take(layer: Layer, value: Int) {
            if (layer.isOuterCopper) outer = minOf(outer ?: value, value) else inner = minOf(inner ?: value, value)
        }

        fun take(item: PlacedItem, judge: Judge) {
            for (layer in item.layers) take(layer, judge.ownClearance(item, layer))
        }
    }

    private fun designRules(): Json {
        val classes = facts.netClasses
        val usual = classes.default.clearance ?: 0
        val clearance = minOf(usual, classes.classes.values.mapNotNull { it.clearance }.minOrNull() ?: usual)
        val judge = Judge(book)
        val pads = Least(usual, usual)
        val widths = Least()
        val zones = Least()
        for (item in items) {
            when (item) {
                is FootprintItem -> item.pads.forEach { pad -> pads.take(pad, judge) }
                is TrackItem -> widths.take((item.item as Track).layer, item.item.width)
                is ZoneItem -> if (item.parent == null && item.item.rule == null && item.item.isOnCopper) zones.take(item, judge)
                else -> Unit
            }
        }
        fun rules(name: String, pad: Int?, width: Int?, zone: Int?) = members(
            "Layers" to Json.Text(name),
            "PadToPad" to pad?.let(::length),
            "PadToTrack" to pad?.let(::length),
            "TrackToTrack" to length(clearance),
            "MinLineWidth" to width?.let(::length),
            "TrackToRegion" to zone?.let(::length),
            "RegionToRegion" to zone?.let(::length),
        )
        val outer = rules("Outer", pads.outer, widths.outer, zones.outer)
        if (board.layers.copperCount <= 2) return Json.Array(listOf(outer))
        return Json.Array(listOf(outer, rules("Inner", pads.inner, widths.inner, zones.inner)))
    }

    private fun file(layer: Layer, name: String): Json? {
        if (layer in LEFT_OUT) return null
        val function = when (layer) {
            Layer.FRONT_PASTE -> "SolderPaste,Top"
            Layer.BACK_PASTE -> "SolderPaste,Bot"
            Layer.FRONT_MASK -> "SolderMask,Top"
            Layer.BACK_MASK -> "SolderMask,Bot"
            Layer.EDGE_CUTS -> "Profile"
            else -> if (layer.isUser) "Other,User" else fileFunction(layer, board.layers.copperCount)
        }
        return members(
            "Path" to Json.Text(name),
            "FileFunction" to Json.Text(function),
            "FilePolarity" to Json.Text(polarity(layer) ?: "Positive"),
        )
    }

    private fun materials(): Json {
        val stackup = board.stackup.fittedTo(board.layers.enabled, board.setup.thickness)
        val given = board.setup.stackup?.layers?.map { it.layer to it.dielectric }
        val isKnown = given == null || given == stackup.layers.map { it.layer to it.dielectric }
        var above = Layer.FRONT_COPPER
        val all = stackup.layers.flatMap { layer ->
            if (layer.kind == StackLayer.Kind.COPPER) above = layer.layer
            layer.sheets.indices.map { material(layer, it, above, isKnown) }
        }
        return Json.Array(all)
    }

    private fun material(layer: StackLayer, number: Int, above: Layer, isKnown: Boolean): Json {
        val sheet = layer.sheets[number]
        val isDielectric = layer.kind == StackLayer.Kind.DIELECTRIC
        val hasMaterial = layer.hasMaterial && isSpecified(layer.sheets.first().material)
        val constrained = sheet.takeIf { hasMaterial && board.stackup.hasDielectricConstraints }
        val part = if (layer.sheets.size > 1) "${number + 1}/${layer.sheets.size}" else ""
        val between = "${board.layers.name(above)}/${board.layers.name(below(above))}"
        val name = when {
            isDielectric -> between + if (part.isEmpty()) "" else " ($part)"
            layer.kind == StackLayer.Kind.COPPER -> board.layers.name(layer.layer)
            else -> layer.typeName
        }
        val kind = "dielectric layer ${layer.dielectric}" + if (part.isEmpty()) "" else " - $part"
        val notes = "Type: $kind (from ${board.layers.name(above)} to ${board.layers.name(below(above))})"
        return members(
            "Type" to Json.Text(TYPES.getValue(layer.kind)),
            "Color" to color(layer, sheet)?.takeIf { isKnown }?.let(Json::Text),
            "Thickness" to if (layer.hasThickness && isKnown) length(sheet.thickness) else null,
            "Material" to if (hasMaterial) Json.Text(sheet.material) else null,
            "DielectricConstant" to constrained?.epsilon?.takeIf { it > 1.0 }?.let { Json.Text(formatNumber(it)) },
            "LossTangent" to constrained?.lossTangent?.takeIf { it > 0.0 }?.let { Json.Text(formatNumber(it)) },
            "Name" to Json.Text(name),
            "Notes" to if (isDielectric) Json.Text(notes) else null,
        )
    }

    private fun isSpecified(text: String) = text.isNotEmpty() && !text.equals(StackLayer.NOT_SPECIFIED, ignoreCase = true)

    /** The next copper layer of the board under [layer]. */
    private fun below(layer: Layer): Layer {
        val next = layer.copperOrdinal + 1
        return if (next >= board.layers.copperCount - 1) Layer.BACK_COPPER else Layer.inner(next)
    }

    /** The colour by a name that readers know, or else by its parts. */
    private fun color(layer: StackLayer, sheet: StackSheet): String? {
        if (!layer.hasColor || !isSpecified(sheet.color)) return null
        if (sheet.color.startsWith("#")) {
            val color = Color.parse(sheet.color) ?: return sheet.color
            return listOf("R" to color.red, "G" to color.green, "B" to color.blue)
                .joinToString("") { (sign, part) -> sign + (part * FULL).rounded() }
        }
        return (if (layer.kind == StackLayer.Kind.DIELECTRIC) DIELECTRIC_COLORS else MASK_COLORS)[sheet.color] ?: sheet.color
    }

    private companion object {
        const val NANOMETRES = 1e6
        const val PLACES = 4
        const val FULL = 255.0
        val LEFT_OUT = LayerSet.of(listOf(Layer.MARGIN, Layer.FRONT_COURTYARD, Layer.BACK_COURTYARD))
        val TYPES = mapOf(
            StackLayer.Kind.COPPER to "Copper",
            StackLayer.Kind.DIELECTRIC to "Dielectric",
            StackLayer.Kind.SOLDER_PASTE to "SolderPaste",
            StackLayer.Kind.SOLDER_MASK to "SolderMask",
            StackLayer.Kind.SILKSCREEN to "Legend",
        )

        /** The colours users can choose that readers do not know by name. */
        val MASK_COLORS = mapOf("Purple" to "R80G0B80", "User defined" to "R128G128B128")
        val DIELECTRIC_COLORS = mapOf(
            "FR4 natural" to "R109G116B75",
            "PTFE natural" to "R252G252B250",
            "Polyimide" to "R205G130B0",
            "Phenolic natural" to "R92G17B6",
            "Aluminum" to "R213G213B213",
            "User defined" to "R128G128B128",
        )
    }
}
