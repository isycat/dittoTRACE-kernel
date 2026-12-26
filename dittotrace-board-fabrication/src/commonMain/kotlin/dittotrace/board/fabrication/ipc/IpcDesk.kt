package dittotrace.board.fabrication.ipc

import dittotrace.board.StackLayer
import dittotrace.board.Stackup
import dittotrace.board.fabrication.ExportStamp
import dittotrace.board.fabrication.Margins
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.FootprintItem
import dittotrace.model.Layer

/** What all parts of the file share: the board, how to write it, and the names of what is on it. */
internal class IpcDesk(val book: RuleBook, val options: IpcOptions, val stamp: ExportStamp) {
    val facts = book.facts
    val board = facts.board
    val plan = IpcPlan(options)
    val measure = IpcMeasure(options.isMetric, options.decimals)
    val names = IpcNames(options.isRevisionB)
    val margins = Margins(book)
    val error: Int = book.settings.maxError
    val stackup: Stackup = board.stackup.fittedTo(board.layers.enabled, board.setup.thickness)

    /** The names of the layers that things can be on. */
    val layerNames = HashMap<Layer, String>()
    val footprints: List<FootprintItem> = ArrayList<FootprintItem>().also { all ->
        facts.view.forEach { if (it is FootprintItem) all += it }
    }
}

/** The name of the board as things of this [kind] have it. */
internal fun IpcDesk.boardName(kind: String): String = names.of(facts.view.texts.project.name, kind)

/** The name of [layer], or that of something else about it that [kind] says. */
internal fun IpcDesk.layerName(layer: Layer, kind: String = "LAYER"): String = names.of(board.layers.name(layer), kind)

/** The name of what goes from one layer to another. */
internal fun IpcDesk.spanName(first: Layer, last: Layer, kind: String): String =
    names.of(board.layers.name(first) + "_" + board.layers.name(last), kind)

/** The name of the sheet with this [number] of a [layer] of the stack. */
internal fun IpcDesk.sheetName(layer: StackLayer, number: Int, kind: String): String {
    val name = if (layer.kind == StackLayer.Kind.DIELECTRIC) "DIELECTRIC_${layer.dielectric}" else board.layers.name(layer.layer)
    return names.of(if (number > 0) "${name}_$number" else name, kind)
}

/** The part of the file that [layer] belongs to, or null for layers that no file has. */
internal val Layer.section: IpcSection? get() = when (this) {
    Layer.FRONT_ADHESIVE, Layer.BACK_ADHESIVE -> IpcSection.OTHER_LAYERS
    Layer.FRONT_PASTE, Layer.BACK_PASTE -> IpcSection.SOLDER_PASTE
    Layer.FRONT_SILK, Layer.BACK_SILK -> IpcSection.SILKSCREEN
    Layer.FRONT_MASK, Layer.BACK_MASK -> IpcSection.SOLDER_MASK
    Layer.EDGE_CUTS -> IpcSection.PROFILE
    Layer.FRONT_FABRICATION, Layer.BACK_FABRICATION -> IpcSection.COMPONENTS
    Layer.FRONT_COURTYARD, Layer.BACK_COURTYARD, Layer.MARGIN -> IpcSection.DOCUMENTATION
    else -> when {
        isOuterCopper -> IpcSection.OUTER_COPPER
        isCopper -> IpcSection.INNER_COPPER
        isUser -> IpcSection.DOCUMENTATION
        else -> null
    }
}

internal operator fun IpcPlan.contains(layer: Layer): Boolean = layer.section.let { it != null && it in this }

/** The names of nets, which are only numbers where the file is not to tell them. */
internal class IpcNetNames(private val desk: IpcDesk) {
    private val nets = desk.board.nets
    private val numbers = HashMap<Int, String>()

    init {
        if (desk.options.hidesNetNames) nets.table.forEach { net, _ -> if (net > 0) numbers[net] = "NET_${numbers.size + 1}" }
    }

    fun of(net: Int, suffix: String = ""): String =
        if (desk.options.hidesNetNames) (numbers[net] ?: "NET_0") + suffix else desk.names.of(nets.name(net) + suffix, "NET")
}

/** The names of the parts of the board. Where several have the same reference, those after the first get a number. */
internal class IpcPartNames(private val desk: IpcDesk) {
    private val given = HashMap<Int, String>()
    private val taken = HashSet<String>()

    fun of(part: FootprintItem): String = given.getOrPut(part.key.handle) {
        if (desk.options.hidesReferences) return@getOrPut "CMP_${given.size + 1}"
        val footprint = part.item
        val reference = footprint.reference.ifEmpty { "NOREF_" + footprint.id.toString().take(ID_PART) }
        val name = desk.names.of(reference, IpcNames.COMPONENT)
        (sequenceOf(name) + generateSequence(1) { it + 1 }.map { "${name}_$it" }).first(taken::add)
    }

    private companion object {
        const val ID_PART = 8
    }
}
