package dittotrace.export

import dittotrace.board.Board
import dittotrace.board.fabrication.DrillOptions
import dittotrace.board.fabrication.GerberOptions
import dittotrace.board.fabrication.PlacementCorrection
import dittotrace.board.fabrication.PlacementOptions
import dittotrace.board.fabrication.StartPoint
import dittotrace.board.fabrication.TestNetlistOptions
import dittotrace.board.fabrication.ipc.IpcOptions
import dittotrace.board.fabrication.pdf.BoardPage
import dittotrace.board.fabrication.pdf.BoardPdfOptions
import dittotrace.board.fabrication.step.StepOptions
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.parts.AssemblyHouse
import dittotrace.parts.PartsListOptions
import dittotrace.parts.PartsTextFormat
import dittotrace.schematic.pdf.SchematicPdfOptions

/** Layers that are switched on and off together where files for a board house are made. */
enum class LayerKind(private val holds: (Layer) -> Boolean) {
    COPPER({ it.isCopper }),
    MASK({ it.isSolderMask }),
    PRINT({ it == Layer.FRONT_SILK || it == Layer.BACK_SILK }),
    PASTE({ it == Layer.FRONT_PASTE || it == Layer.BACK_PASTE }),
    OUTLINE({ it == Layer.EDGE_CUTS }),
    ;

    companion object {
        /** The layers of [board] that are of one of [kinds]. */
        fun layers(board: Board, kinds: Set<LayerKind> = entries.toSet()): LayerSet {
            val layers = (0 until Layer.COUNT).map(::Layer).filter { it in board.layers.enabled }
            return LayerSet.of(layers.filter { layer -> kinds.any { it.holds(layer) } })
        }
    }
}

/** Gerber files that a placing machine reads, and whether they show the outlines of the parts. */
data class PlacementDrawing(val options: PlacementOptions = PlacementOptions(), val hasOutlines: Boolean = true)

/** A parts list as a file: a workbook, or text in this [format]. */
data class PartsTable(
    val options: PartsListOptions = PartsListOptions.USUAL,
    val format: PartsTextFormat = PartsTextFormat.COMMAS,
    val isWorkbook: Boolean = false,
)

/** Which files to make of a design, and how. What is null is not made. */
data class ExportChoice(
    val gerbers: GerberOptions? = null,
    val drills: DrillOptions? = null,
    val ipc: IpcOptions? = null,
    /** The nets for the electrical test of the bare board. */
    val testNetlist: TestNetlistOptions? = null,
    val parts: PartsTable? = null,
    val placement: PlacementOptions? = null,
    val placementDrawing: PlacementDrawing? = null,
    val boardDrawing: BoardPdfOptions? = null,
    val schematicDrawing: SchematicPdfOptions? = null,
    val model: StepOptions? = null,
    /** Whether the files for each purpose are in a folder of their own. */
    val hasFolders: Boolean = false,
    /** Whether a board may be made with other fonts than its texts ask for, where these are not here. */
    val takesOtherFonts: Boolean = false,
) {
    /** This with all places counted from [start]. */
    fun startingAt(start: StartPoint): ExportChoice = copy(
        gerbers = gerbers?.run { copy(plot = plot.copy(start = start)) },
        drills = drills?.copy(start = start),
        testNetlist = testNetlist?.copy(start = start),
        placement = placement?.copy(start = start),
        placementDrawing = placementDrawing?.run { copy(options = options.copy(start = start)) },
        model = model?.copy(start = start),
    )

    companion object {
        /** What a board house needs to make [board]: Gerber files of its layers, drill files, and the nets to test it by. */
        fun forBoardHouse(board: Board, kinds: Set<LayerKind> = LayerKind.entries.toSet()): ExportChoice =
            ExportChoice(GerberOptions(LayerKind.layers(board, kinds)), DrillOptions(), testNetlist = TestNetlistOptions(StartPoint.SHEET))

        /** All that is needed to make [board] and to fit its parts. */
        fun wholeSet(board: Board): ExportChoice = forBoardHouse(board).copy(
            parts = PartsTable(),
            placement = PlacementOptions(),
            boardDrawing = drawingForMaking(),
            hasFolders = true,
        )

        /**
         * What [house] needs to make [board] and to fit its parts: the files of a bare board, and its parts list and placement file as it
         * reads them. How a house sees that parts lie in their tapes is not known here, so [corrections] have to come from elsewhere.
         */
        fun forAssembly(board: Board, house: AssemblyHouse, corrections: List<PlacementCorrection> = emptyList()): ExportChoice =
            forBoardHouse(board).copy(parts = PartsTable(house.parts), placement = house.placement(corrections), hasFolders = true)

        /** A drawing of the outline of a board with what is noted beside it, its holes, and what it is made of. */
        fun drawingForMaking(): BoardPdfOptions {
            val outline = BoardPage("Board", listOf(Layer.EDGE_CUTS, Layer.DRAWINGS))
            return BoardPdfOptions(listOf(outline), hasDrillMaps = true, hasStack = true, colors = null)
        }
    }
}
