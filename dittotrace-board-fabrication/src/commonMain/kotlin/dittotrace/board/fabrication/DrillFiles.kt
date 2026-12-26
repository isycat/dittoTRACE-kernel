package dittotrace.board.fabrication

import dittotrace.board.rules.BoardFacts
import dittotrace.geometry.Point
import dittotrace.model.Layer

/** Which drill files to make, and how. */
data class DrillOptions(
    /** Null for drill files in the Gerber format. */
    val excellon: ExcellonFormat? = ExcellonFormat(),
    /** Whether places count from the origin that the board sets for its files, and not from that of the sheet. */
    val isFromOrigin: Boolean = false,
    /** Digits after the point in Gerber drill files, 5 or 6. */
    val gerberDecimals: Int = 6,
    /** Whether Gerber drill files say which vias the solder mask covers, which can be many. */
    val listsMaskedVias: Boolean = false,
    /** Whether to add a drawing of the holes, with a sign for each size. */
    val hasMap: Boolean = false,
    val hasReport: Boolean = false,
)

/** The drill files of a board: one for each span of layers, with bare holes apart where not said otherwise. */
fun drillFiles(facts: BoardFacts, options: DrillOptions, stamp: ExportStamp): List<ExportedFile> {
    val desk = DrillDesk(facts, options, stamp)
    return buildList {
        addAll(if (options.excellon != null) excellonFiles(desk, options.excellon) else GerberDrills(desk).files())
        if (options.hasMap) addAll(drillMaps(desk))
        if (options.hasReport) add(drillReport(desk))
    }
}

/** What is at hand while drill files are made. */
internal class DrillDesk(val facts: BoardFacts, val options: DrillOptions, val stamp: ExportStamp) {
    val name: String = facts.view.texts.project.name
    val copperLayers: Int = facts.board.layers.copperCount
    val holes: Holes = Holes(facts)
    val origin: Point = if (options.isFromOrigin) facts.board.setup.origin else Point.ZERO
    val isMerged: Boolean = options.excellon?.isMerged == true

    /** The holes of a file, or none where the file is not needed. */
    class Set(val span: DrillSpan, val plating: Plating, val tools: List<DrillTool>)

    /** What goes into each file. The files for holes through the whole board are there even where they are empty. */
    val sets: List<Set> = buildList {
        val plating = if (isMerged) Plating.BOTH else Plating.PLATED
        for (span in holes.spans) add(Set(span, plating, holes.tools(span, plating)))
        if (!isMerged) add(Set(DrillSpan(), Plating.BARE, holes.tools(DrillSpan(), Plating.BARE)))
    }

    val wanted: List<Set> get() = sets.filter { it.tools.isNotEmpty() || it.span.isThrough }

    /** The name of the file for [span] without its ending. */
    fun fileName(span: DrillSpan, plating: Plating): String = name + when {
        span.isWidening -> "_Backdrills_Drill_${layerNumber(span.first, copperLayers)}_${layerNumber(span.last, copperLayers)}"
        plating == Plating.BARE -> "-NPTH"
        !span.isThrough -> "-" + spanName(span)
        plating == Plating.PLATED -> "-PTH"
        else -> ""
    }

    fun spanName(span: DrillSpan): String = layerWord(span.top) + "-" + layerWord(span.bottom)
}

/** The name of a copper layer that is the same on every board. */
internal fun layerWord(layer: Layer): String = when (layer) {
    Layer.FRONT_COPPER -> "front"
    Layer.BACK_COPPER -> "back"
    else -> "in${layer.copperOrdinal}"
}
