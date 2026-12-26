package dittotrace.board.fabrication.ipc

import dittotrace.board.StackLayer
import dittotrace.board.StackSheet
import dittotrace.drawing.Color
import dittotrace.maths.rounded
import dittotrace.model.Layer

/** What the board is made of, layer by layer. */
internal class IpcStack(private val desk: IpcDesk) {
    private val board = desk.board
    private val measure = desk.measure
    private val stackup = desk.stackup
    private val plan = desk.plan
    private val finish = FINISHES[stackup.finish.uppercase()] ?: if (stackup.finish.isEmpty()) "" else "OTHER"

    /** Whether the finish of the outer copper is a layer of its own. */
    private val hasFinish = !desk.options.isRevisionB && finish.isNotEmpty()

    private inline fun forEachSheet(action: (StackLayer, Int) -> Unit) {
        for (layer in stackup.layers) for (number in layer.sheets.indices) action(layer, number)
    }

    private val StackLayer.isDielectric get() = kind == StackLayer.Kind.DIELECTRIC

    private fun isIncluded(layer: StackLayer) = if (layer.isDielectric) IpcSection.DIELECTRICS in plan else layer.layer in plan

    /** The colours that masks, silkscreens and dielectrics are to have. */
    fun colors(): IpcNode {
        val dictionary = IpcNode("DictionaryColor")
        if (IpcSection.STACKUP !in plan) return dictionary
        forEachSheet { layer, number ->
            val name = desk.sheetName(layer, number, LAYER)
            val color = color(layer, layer.sheets[number])
            if (color != null) {
                val entry = dictionary.add("EntryColor", "id" to desk.names.of(name, "COLOR"))
                entry.add("Color", "r" to color[0].toString(), "g" to color[1].toString(), "b" to color[2].toString())
            }
        }
        return dictionary
    }

    private fun color(layer: StackLayer, sheet: StackSheet): List<Int>? {
        if (!layer.hasColor || !sheet.color.startsWith("#")) return (if (layer.isDielectric) DIELECTRIC_COLORS else COLORS)[sheet.color]
        val color = Color.parse(sheet.color) ?: return null
        return listOf(color.red, color.green, color.blue).map { (it * FULL).rounded() }
    }

    /** What each layer is made of. */
    fun addSpecs(header: IpcNode) {
        if (IpcSection.STACKUP !in plan && IpcSection.DIELECTRICS !in plan) return
        forEachSheet { layer, number -> header.add("Spec", "name" to desk.sheetName(layer, number, SPEC)).describe(layer, number) }
        if (!hasFinish) return
        val node = header.add("Spec", "name" to FINISH).add("SurfaceFinish", "type" to finish)
        if (finish == "OTHER") node.set("comment", stackup.finish)
    }

    private fun IpcNode.describe(layer: StackLayer, number: Int) {
        val general = add("General", "type" to "MATERIAL")
        fun tell(text: String) = general.add("Property", "text" to text)
        fun electric(type: String, value: Double) = add("Dielectric", "type" to type).add("Property", "value" to measure.number(value))
        val sheet = layer.sheets[number]
        val color = sheet.color.ifEmpty { StackLayer.NOT_SPECIFIED }
        when (layer.kind) {
            StackLayer.Kind.COPPER -> {
                tell("COPPER")
                add("Conductor", "type" to "CONDUCTIVITY").add("Property", "unit" to "SIEMENS/M", "value" to COPPER_CONDUCTIVITY)
            }
            StackLayer.Kind.DIELECTRIC -> {
                tell(sheet.material)
                tell("Type : ${layer.typeName}")
                electric("DIELECTRIC_CONSTANT", sheet.epsilon)
                electric("LOSS_TANGENT", sheet.lossTangent)
            }
            StackLayer.Kind.SILKSCREEN, StackLayer.Kind.SOLDER_MASK -> {
                val isMask = layer.kind == StackLayer.Kind.SOLDER_MASK
                tell(if (isMask) "SOLDERMASK" else layer.typeName)
                tell("Color : $color")
                tell("Type : ${layer.typeName}")
                if (isMask && sheet.epsilon > 1.0) electric("DIELECTRIC_CONSTANT", sheet.epsilon)
                if (isMask && sheet.lossTangent > 0.0) electric("LOSS_TANGENT", sheet.lossTangent)
            }
            else -> general.add("Property")
        }
    }

    /** Lists the layers of the stack and then all others of the board that the file has. */
    fun addLayers(data: IpcNode) {
        val listed = HashSet<Layer>()
        forEachSheet { layer, number ->
            val name = desk.sheetName(layer, number, LAYER)
            if (!layer.isDielectric) desk.layerNames.getOrPut(layer.layer) { name }
            if (isIncluded(layer)) {
                val node = data.add("Layer", "name" to name)
                if (layer.isDielectric) {
                    node.describe(if (layer.typeName == "core") "DIELCORE" else "DIELPREG", "INTERNAL")
                } else {
                    listed += layer.layer
                    node.describe(layer.layer)
                }
            }
        }
        for (layer in board.layers.enabled) {
            if (layer in listed || layer !in plan) continue
            val name = desk.layerNames.getOrPut(layer) { desk.layerName(layer) }
            data.add("Layer", "name" to name).describe(layer)
        }
        if (!hasFinish || IpcSection.OTHER_LAYERS !in plan) return
        data.add("Layer", "name" to TOP_COATING, "layerFunction" to "COATINGCOND", "side" to "TOP", "polarity" to "POSITIVE")
        data.add("Layer", "name" to BOTTOM_COATING, "layerFunction" to "COATINGCOND", "side" to "BOTTOM", "polarity" to "POSITIVE")
    }

    private fun IpcNode.describe(function: String, side: String) =
        set("layerFunction", function).set("polarity", "POSITIVE").set("side", side)

    private fun IpcNode.describe(layer: Layer) {
        val side = when {
            layer == Layer.EDGE_CUTS -> "ALL"
            layer.isInnerCopper -> "INTERNAL"
            layer.isFront -> "TOP"
            layer.isBack -> "BOTTOM"
            else -> "NONE"
        }
        describe(function(layer), side)
    }

    private fun function(layer: Layer): String = when (layer) {
        Layer.FRONT_COURTYARD, Layer.BACK_COURTYARD -> "COURTYARD"
        else -> when (layer.section) {
            IpcSection.OTHER_LAYERS -> "GLUE"
            IpcSection.SOLDER_PASTE -> "SOLDERPASTE"
            IpcSection.SILKSCREEN -> "SILKSCREEN"
            IpcSection.SOLDER_MASK -> "SOLDERMASK"
            IpcSection.PROFILE -> "BOARD_OUTLINE"
            IpcSection.COMPONENTS -> "ASSEMBLY"
            IpcSection.OUTER_COPPER, IpcSection.INNER_COPPER -> "CONDUCTOR"
            else -> "DOCUMENT"
        }
    }

    /** Says in which order the layers lie and how thick they are. */
    fun addStackup(data: IpcNode) {
        if (IpcSection.STACKUP !in plan) return
        val thickness = measure.length(stackup.thickness)
        val node = data.add("Stackup", "name" to "Primary_Stackup", "overallThickness" to thickness).exact().set("whereMeasured", "MASK")
        if (!desk.options.isRevisionB) node.set("stackupStatus", "PROPOSED")
        val group = node.add("StackupGroup", "name" to "Primary_Stackup_Group", "thickness" to thickness).exact()
        val hasCoating = hasFinish && IpcSection.OTHER_LAYERS in plan
        fun row(layer: String, thickness: Int, spec: String) {
            val number = group.children.size.toString()
            val row = group.add("StackupLayer", "layerOrGroupRef" to layer, "thickness" to measure.length(thickness)).exact()
            row.set("sequence", number).add("SpecRef", "id" to spec)
        }
        forEachSheet { layer, number ->
            if (hasCoating && layer.layer == Layer.FRONT_COPPER) row(TOP_COATING, 0, FINISH)
            if (isIncluded(layer)) {
                row(desk.sheetName(layer, number, LAYER), layer.sheets[number].thickness, desk.sheetName(layer, number, SPEC))
            }
            if (hasCoating && layer.layer == Layer.BACK_COPPER) row(BOTTOM_COATING, 0, FINISH)
        }
    }

    private fun IpcNode.exact() = set("tolPlus", "0.0").set("tolMinus", "0.0")

    private companion object {
        const val LAYER = "LAYER"
        const val SPEC = "SPEC_LAYER"
        const val FINISH = "SURFACE_FINISH"
        const val TOP_COATING = "COATING_TOP"
        const val BOTTOM_COATING = "COATING_BOTTOM"
        const val COPPER_CONDUCTIVITY = "5.959E7"
        const val FULL = 255.0

        /** What the format calls the finishes that users can choose. No name stands for none. */
        val FINISHES = mapOf(
            "ENIG" to "ENIG-N",
            "ENEPIG" to "ENEPIG-N",
            "HAL SNPB" to "S",
            "HAL LEAD-FREE" to "S",
            "HARD GOLD" to "G",
            "IMMERSION TIN" to "ISn",
            "IMMERSION NICKEL" to "N",
            "IMMERSION SILVER" to "IAg",
            "IMMERSION GOLD" to "DIG",
            "HT_OSP" to "HT_OSP",
            "OSP" to "OSP",
            "NONE" to "",
            "NOT SPECIFIED" to "",
            "USER DEFINED" to "",
        )
        val COLORS = mapOf(
            "Green" to listOf(60, 150, 80),
            "Red" to listOf(128, 0, 0),
            "Blue" to listOf(0, 0, 128),
            "Purple" to listOf(80, 0, 80),
            "Black" to listOf(20, 20, 20),
            "White" to listOf(200, 200, 200),
            "Yellow" to listOf(128, 128, 0),
            "User defined" to listOf(128, 128, 128),
        )
        val DIELECTRIC_COLORS = mapOf(
            "FR4 natural" to listOf(109, 116, 75),
            "PTFE natural" to listOf(252, 252, 250),
            "Polyimide" to listOf(205, 130, 0),
            "Phenolic natural" to listOf(92, 17, 6),
            "Aluminum" to listOf(213, 213, 213),
            "User defined" to listOf(128, 128, 128),
        )
    }
}
