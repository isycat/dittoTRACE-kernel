package dittotrace.board.files

import dittotrace.board.BoardLayers
import dittotrace.board.BoardSetup
import dittotrace.board.DielectricModel
import dittotrace.board.DrillMark
import dittotrace.board.DrillSymbols
import dittotrace.board.StackLayer
import dittotrace.board.StackSheet
import dittotrace.board.Stackup
import dittotrace.board.Tolerance
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.anyText
import dittotrace.files.currentName
import dittotrace.files.int
import dittotrace.files.length
import dittotrace.files.lists
import dittotrace.files.onlyDouble
import dittotrace.files.onlyFlag
import dittotrace.files.onlyLength
import dittotrace.files.onlyPoint
import dittotrace.files.onlyText
import dittotrace.files.text
import dittotrace.files.unexpected
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.syntax.Token
import dittotrace.syntax.int
import kotlin.math.abs

private val USES = BoardLayers.Use.entries.associateBy { it.name.lowercase() }

private val OLD_NAMES = mapOf(
    Layer.BACK_ADHESIVE to listOf("Adesivo.Retro", "Kleju_Dolna", "Dessous.Adhes"),
    Layer.FRONT_ADHESIVE to listOf("Adesivo.Fronte", "Kleju_Gorna", "Dessus.Adhes"),
    Layer.BACK_PASTE to listOf("Pasta.Retro", "Pasty_Dolna", "Dessous.Pate"),
    Layer.FRONT_PASTE to listOf("Pasta.Fronte", "Pasty_Gorna", "Dessus.Pate"),
    Layer.BACK_SILK to listOf("Serigrafia.Retro", "Opisowa_Dolna", "Dessous.SilkS"),
    Layer.FRONT_SILK to listOf("Serigrafia.Fronte", "Opisowa_Gorna", "Dessus.SilkS"),
    Layer.BACK_MASK to listOf("Maschera.Retro", "Maski_Dolna", "Dessous.Masque"),
    Layer.FRONT_MASK to listOf("Maschera.Fronte", "Maski_Gorna", "Dessus.Masque"),
    Layer.DRAWINGS to listOf("Grafica", "Rysunkowa", "Dessin.User"),
    Layer.COMMENTS to listOf("Commenti", "Komentarzy"),
    Layer.ECO_1 to listOf("Eco1", "ECO1"),
    Layer.ECO_2 to listOf("Eco2", "ECO2"),
    Layer.EDGE_CUTS to listOf("Contorno.scheda", "Krawedziowa", "Contours.Ci"),
).flatMap { (layer, names) -> names.map { it to layer } }.toMap()

private class LayerEntry(val name: String, val use: BoardLayers.Use?, val userName: String)

/** The layers that every board has. */
private val NEEDED_LAYERS = LayerSet.of(
    listOf(
        Layer.FRONT_COPPER,
        Layer.BACK_COPPER,
        Layer.FRONT_COURTYARD,
        Layer.BACK_COURTYARD,
        Layer.EDGE_CUTS,
        Layer.MARGIN,
    ),
)

/** Reads the layers of a board and tells [frame] what the file calls them. */
internal fun KicadReader.boardLayers(frame: ReadFrame): BoardLayers {
    val entries = mutableListOf<LayerEntry>()
    while (next() != Token.CLOSE) entries += layerEntry()
    val copperCount = entries.indexOfFirst { it.use == null }.let { if (it < 0) entries.size else it }
    if (copperCount < 2 || copperCount % 2 != 0) fail("a board cannot have $copperCount copper layers")
    var enabled = NEEDED_LAYERS
    val names = mutableMapOf<Layer, String>()
    val uses = mutableMapOf<Layer, BoardLayers.Use>()
    entries.forEachIndexed { i, entry ->
        val named = Layer.ofFileName(entry.name)
        val layer = when {
            i == 0 -> Layer.FRONT_COPPER
            i == copperCount - 1 -> Layer.BACK_COPPER
            i < copperCount -> if (named == Layer.UNDEFINED) Layer.inner(i) else named
            named != Layer.UNDEFINED -> named
            else -> OLD_NAMES[entry.name] ?: fail("no layer is called ${entry.name}")
        }
        frame.nameLayer(entry.name, layer)
        enabled += layer
        if (entry.userName.isNotEmpty()) names[layer] = entry.userName
        entry.use?.let { uses[layer] = it }
    }
    return BoardLayers(enabled, names, uses)
}

private fun KicadReader.layerEntry(): LayerEntry {
    if (token != Token.OPEN) fail("a layer is needed here")
    int()
    val name = anyText()
    val use = USES[text()]
    var userName = ""
    while (next() != Token.CLOSE) {
        // Which layers show is up to the program that shows them.
        if (word != Word.HIDE) userName = currentName()
    }
    if (version < Versions.USER_LAYER_NAMES) userName = name
    return LayerEntry(name, use, userName)
}

/** The words in setups that say what design rules or the program now do. */
private val PASSED_OVER = setOf(
    "last_trace_width",
    "user_trace_width",
    "trace_clearance",
    "zone_clearance",
    "zone_45_only",
    "clearance_min",
    "trace_min",
    "via_size",
    "via_drill",
    "via_min_annulus",
    "via_min_size",
    "through_hole_min",
    "via_min_drill",
    "hole_to_hole_min",
    "user_via",
    "uvia_size",
    "uvia_drill",
    "uvias_allowed",
    "blind_buried_vias_allowed",
    "uvia_min_size",
    "uvia_min_drill",
    "user_diff_pair",
    "segment_width",
    "edge_width",
    "mod_edge_width",
    "pcb_text_width",
    "mod_text_width",
    "pcb_text_size",
    "mod_text_size",
    "defaults",
    "pad_size",
    "pad_drill",
    "visible_elements",
    "max_error",
    "filled_areas_thickness",
)

/** Reads the setup of a board on top of [plain]. */
internal fun KicadReader.boardSetup(plain: BoardSetup, frame: ReadFrame): BoardSetup {
    var setup = plain
    openLists {
        setup = when (it) {
            null -> setup.also { passOver() }
            Word.STACKUP -> setup.copy(stackup = stackup())
            Word.PAD_TO_MASK_CLEARANCE -> setup.copy(maskExpansion = onlyLength())
            Word.SOLDER_MASK_MIN_WIDTH -> setup.copy(minMaskWidth = onlyLength())
            Word.PAD_TO_PASTE_CLEARANCE -> setup.copy(pasteMargin = onlyLength())
            Word.PAD_TO_PASTE_CLEARANCE_RATIO -> setup.copy(pasteMarginRatio = onlyDouble())
            Word.ALLOW_SOLDERMASK_BRIDGES_IN_FOOTPRINTS -> setup.copy(allowsMaskBridges = onlyFlag())
            Word.TENTING, Word.COVERING, Word.PLUGGING -> {
                val (front, back) = sides().let { sides -> (sides.first ?: false) to (sides.second ?: false) }
                val vias = setup.vias
                setup.copy(
                    vias = when (it) {
                        Word.TENTING -> vias.copy(hasFrontMask = front, hasBackMask = back)
                        Word.COVERING -> vias.copy(isFrontCovered = front, isBackCovered = back)
                        else -> vias.copy(isFrontPlugged = front, isBackPlugged = back)
                    },
                )
            }
            Word.CAPPING -> setup.copy(vias = setup.vias.copy(isCapped = onlyFlag()))
            Word.FILLING -> setup.copy(vias = setup.vias.copy(isFilled = onlyFlag()))
            Word.AUX_AXIS_ORIGIN -> setup.copy(origin = onlyPoint())
            Word.GRID_ORIGIN -> setup.copy(gridOrigin = onlyPoint())
            Word.DRILL_SYMBOL_PROFILE -> setup.copy(drillSymbols = drillSymbols())
            Word.ZONE_DEFAULTS -> {
                val offsets = LinkedHashMap(setup.hatchOffsets)
                lists { part -> if (part == Word.PROPERTY) hatchOffset(frame, offsets) else unexpected() }
                setup.copy(hatchOffsets = offsets)
            }
            Word.PCBPLOTPARAMS -> {
                val plotting = plotting()
                // Whether vias show in the mask was once a setting for plots.
                val showsVias = plotting[VIAS_ON_MASK] == "yes"
                setup.copy(
                    vias = if (VIAS_ON_MASK in plotting) {
                        setup.vias.copy(hasFrontMask = !showsVias, hasBackMask = !showsVias)
                    } else {
                        setup.vias
                    },
                    plotting = plotting - VIAS_ON_MASK,
                )
            }
            else -> setup.also { passOver() }
        }
    }
    return setup
}

private fun KicadReader.passOver() {
    if (currentText() !in PASSED_OVER) unexpected()
    skip()
}

private fun kindOf(layer: Layer): StackLayer.Kind? = when (layer) {
    Layer.FRONT_SILK, Layer.BACK_SILK -> StackLayer.Kind.SILKSCREEN
    Layer.FRONT_MASK, Layer.BACK_MASK -> StackLayer.Kind.SOLDER_MASK
    Layer.FRONT_PASTE, Layer.BACK_PASTE -> StackLayer.Kind.SOLDER_PASTE
    Layer.UNDEFINED -> StackLayer.Kind.DIELECTRIC
    else -> if (layer.isCopper) StackLayer.Kind.COPPER else null
}

private const val MOST_STACK_LAYERS = 128

private fun KicadReader.stackup(): Stackup {
    var stackup = Stackup(emptyList())
    val layers = mutableListOf<StackLayer>()
    var dielectrics = 0
    var isRepeated = false
    lists {
        when (it) {
            Word.LAYER -> {
                val layer = Layer.ofFileName(text())
                val kind = kindOf(layer) ?: fail("this layer is not made of anything")
                if (kind == StackLayer.Kind.DIELECTRIC) dielectrics++
                val read = stackLayer(StackLayer(kind, "", emptyList(), layer, maxOf(1, dielectrics)))
                // Once files could be written with the whole stack twice.
                isRepeated = isRepeated || (layer != Layer.UNDEFINED && layers.any { other -> other.layer == layer })
                if (!isRepeated && layers.size < MOST_STACK_LAYERS) layers += read
            }
            Word.COPPER_FINISH -> stackup = stackup.copy(finish = onlyText())
            Word.EDGE_PLATING -> stackup = stackup.copy(hasEdgePlating = onlyFlag())
            Word.DIELECTRIC_CONSTRAINTS -> stackup = stackup.copy(hasDielectricConstraints = onlyFlag())
            Word.EDGE_CONNECTOR -> {
                next()
                stackup = stackup.copy(
                    edgeConnector = when (word) {
                        Word.YES -> Stackup.EdgeConnector.PLAIN
                        Word.BEVELLED -> Stackup.EdgeConnector.BEVELLED
                        else -> Stackup.EdgeConnector.NONE
                    },
                )
                close()
            }
            Word.CASTELLATED_PADS -> skip()
            else -> unexpected()
        }
    }
    return stackup.copy(layers = layers)
}

/** Reads the sheets of a layer that is as [plain] besides. */
private fun KicadReader.stackLayer(plain: StackLayer): StackLayer {
    var typeName = plain.typeName
    val sheets = mutableListOf(StackLayer.usualSheet(plain.kind))
    while (next() != Token.CLOSE) {
        if (token != Token.OPEN) {
            if (word != Word.ADDSUBLAYER) unexpected()
            sheets += StackSheet()
            continue
        }
        next()
        val sheet = sheets.removeLast()
        sheets += when (word) {
            Word.TYPE -> sheet.also { typeName = onlyText() }
            Word.THICKNESS -> {
                val thickness = length()
                var isLocked = false
                while (next() != Token.CLOSE) if (word == Word.LOCKED) isLocked = plain.kind == StackLayer.Kind.DIELECTRIC
                sheet.copy(thickness = thickness, isThicknessLocked = isLocked)
            }
            Word.MATERIAL -> sheet.copy(material = onlyText())
            Word.EPSILON_R -> sheet.copy(epsilon = onlyDouble())
            Word.LOSS_TANGENT -> sheet.copy(lossTangent = onlyDouble())
            Word.SPEC_FREQUENCY -> sheet.copy(frequency = onlyDouble())
            Word.DIELECTRIC_MODEL -> {
                next()
                val model = when (word) {
                    Word.CONSTANT -> DielectricModel.CONSTANT
                    Word.DJORDJEVIC_SARKAR -> DielectricModel.DJORDJEVIC_SARKAR
                    else -> unexpected()
                }
                close()
                sheet.copy(model = model)
            }
            Word.COLOR -> sheet.copy(color = stackColor(onlyText(), plain.kind))
            else -> sheet.also { skip() }
        }
    }
    return plain.copy(typeName = typeName, sheets = sheets)
}

/** The color of a layer, to which older files did not add how opaque it is. */
private fun KicadReader.stackColor(color: String, kind: StackLayer.Kind): String {
    if (!color.startsWith("#") || version >= Versions.COLORS_WITH_ALPHA) return color
    return color.take(COLOR_DIGITS).uppercase() + if (kind == StackLayer.Kind.SOLDER_MASK) "D4" else "FF"
}

private const val COLOR_DIGITS = 7

private val GROUP_KEYS = DrillSymbols.GroupKey.entries.associateBy { it.name.lowercase() }

private val POLICIES = DrillSymbols.Policy.entries.associateBy { it.name.lowercase() }

private fun KicadReader.drillSymbols(): DrillSymbols {
    var symbols = DrillSymbols(groupedBy = emptySet())
    val marks = mutableMapOf<String, DrillMark>()
    openLists {
        when (it) {
            Word.NAME -> {
                symbols = symbols.copy(name = anyText())
                close()
            }
            Word.GROUP_BY -> {
                val keys = mutableSetOf<DrillSymbols.GroupKey>()
                while (next() != Token.CLOSE) GROUP_KEYS[currentText()]?.let { key -> keys += key }
                symbols = symbols.copy(groupedBy = keys)
            }
            Word.DEFAULT_MARKS -> {
                symbols = symbols.copy(policy = POLICIES[anyText()] ?: symbols.policy)
                close()
            }
            Word.SIZE -> symbols = symbols.copy(size = onlyLength())
            Word.WIDTH -> symbols = symbols.copy(lineWidth = onlyLength())
            Word.FREEZE_ASSIGNMENTS -> symbols = symbols.copy(keepsMarks = onlyFlag())
            Word.TOLERANCE -> symbols = tolerances(symbols)
            Word.ASSIGNMENT -> assignment(marks)
            else -> skip()
        }
    }
    return symbols.copy(marks = marks)
}

private fun KicadReader.onlyTolerance() = Tolerance(abs(length()), abs(onlyLength()))

private fun KicadReader.tolerances(plain: DrillSymbols): DrillSymbols {
    var symbols = plain
    openLists {
        when (it) {
            Word.PLATED -> symbols = symbols.copy(platedTolerance = onlyTolerance())
            Word.NON_PLATED -> symbols = symbols.copy(unplatedTolerance = onlyTolerance())
            Word.DRILL -> {
                next()
                val isPlated = word == Word.PLATED
                if (!isPlated && word != Word.NON_PLATED) unexpected()
                val key = DrillSymbols.SizeKey(isPlated, length())
                symbols = symbols.copy(sizeTolerances = symbols.sizeTolerances + (key to onlyTolerance()))
            }
            else -> skip()
        }
    }
    return symbols
}

private fun KicadReader.assignment(marks: MutableMap<String, DrillMark>) {
    var key = ""
    var sign: DrillMark.Sign = DrillMark.Shape(0)
    var description = ""
    openLists {
        when (it) {
            Word.KEY -> {
                key = anyText()
                close()
            }
            Word.MARK -> {
                sign = when (anyText()) {
                    "shape" -> DrillMark.Shape(int())
                    "letter" -> DrillMark.Letter(anyText())
                    "size_text" -> DrillMark.SizeText
                    else -> sign
                }
                close()
            }
            Word.DESCR -> {
                description = anyText()
                close()
            }
            else -> skip()
        }
    }
    if (key.isNotEmpty()) marks[key] = DrillMark(sign, description)
}
