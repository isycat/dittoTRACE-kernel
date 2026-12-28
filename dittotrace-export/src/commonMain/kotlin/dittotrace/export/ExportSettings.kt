package dittotrace.export

import dittotrace.board.Board
import dittotrace.board.fabrication.DrillOptions
import dittotrace.board.fabrication.GerberOptions
import dittotrace.board.fabrication.PlacementCorrection
import dittotrace.board.fabrication.PlacementOptions
import dittotrace.board.fabrication.PlotOptions
import dittotrace.board.fabrication.StartPoint
import dittotrace.board.fabrication.TestNetlistOptions
import dittotrace.board.fabrication.ipc.IpcOptions
import dittotrace.board.fabrication.pdf.BoardColors
import dittotrace.board.fabrication.pdf.BoardPage
import dittotrace.board.fabrication.pdf.BoardPdfOptions
import dittotrace.board.fabrication.step.StepOptions
import dittotrace.drawing.DrawingSheet
import dittotrace.drawing.Paper
import dittotrace.files.usualDrawingSheet
import dittotrace.model.Layer
import dittotrace.parts.AssemblyHouse
import dittotrace.schematic.pdf.SchematicColors
import dittotrace.schematic.pdf.SchematicPdfOptions

/** The files that can be made of a design, by what they are chosen as. */
enum class ExportKind {
    GERBERS,
    DRILLS,
    IPC_2581,
    TEST_NETLIST,
    PARTS_LIST,
    PLACEMENT,

    /** Gerber files with the parts, which some placing machines read. */
    PLACEMENT_DRAWING,
    DRAWING_FOR_MAKING,
    SCHEMATIC_PDF,
    LAYERS_PDF,
    MODEL,
}

/** What is on the drawing that a board is made by, beside the outline of the board. */
data class MakingDrawing(val hasHoles: Boolean = true, val hasStack: Boolean = true, val hasDrawingSheet: Boolean = true)

/** How the PDF files of the schematic and of the layers of a board look. */
data class PdfSettings(
    /** Whether they have colours, and are not black on white. */
    val isColored: Boolean = true,
    val hasDrawingSheet: Boolean = true,
    /** Whether the pages of the schematic have the colour of the paper on the screen. */
    val hasPaperColor: Boolean = false,
    /** The paper that the sheets of the schematic are made to fit, or null where each has its own. */
    val paper: Paper.Size? = null,
    /** Whether layers of the back are seen from behind. */
    val mirrorsBack: Boolean = false,
    /** Whether a board fills most of the paper, and is not drawn in its size. */
    val fillsPaper: Boolean = false,
    val holes: BoardPdfOptions.HoleMarks = BoardPdfOptions.HoleMarks.REAL,
)

/** What drawings of a design look like that no preset says: the drawing sheets of the project, and the colours of the one who draws. */
class ExportLooks(
    val schematicSheet: DrawingSheet = usualDrawingSheet(),
    val boardSheet: DrawingSheet = usualDrawingSheet(),
    val schematicColors: SchematicColors = SchematicColors(),
    val boardColors: BoardColors = BoardColors(),
)

/**
 * All that can be set for an export and is the same for every board, so that it can be kept as a preset. The settings of a file are
 * kept even where that file is not in the set.
 *
 * What a design or a person has of their own is not among them, and comes in with [choice]. Where it is found in here all the same, as the
 * layers of [gerbers], a start point of single files or the corrections of [placement], it does not count.
 */
data class ExportSettings(
    /** What is made where the whole set is. */
    val files: Set<ExportKind> = WHOLE_SET,
    /** Whom the files are for, where that is a company that also fits the parts. */
    val house: AssemblyHouse? = null,
    /** Where all files count places from. */
    val start: StartPoint = StartPoint.SHEET,
    /** The layers that Gerber files and the PDF file of the layers are made of. */
    val layers: Set<LayerKind> = LayerKind.entries.toSet(),
    val gerbers: GerberOptions = GerberOptions(),
    val drills: DrillOptions = DrillOptions(),
    val ipc: IpcOptions = IpcOptions(),
    val testNetlist: TestNetlistOptions = TestNetlistOptions(),
    val parts: PartsTable = PartsTable(),
    val placement: PlacementOptions = PlacementOptions(),
    /** Whether Gerber files with the parts show the outlines of these. */
    val hasPartOutlines: Boolean = true,
    val drawing: MakingDrawing = MakingDrawing(),
    val pdf: PdfSettings = PdfSettings(),
    val model: StepOptions = StepOptions(),
    /** Whether the files for each purpose are in a folder of their own. */
    val hasFolders: Boolean = true,
) {
    /** Whether files made with [other] could differ from those made with these, or be other ones. */
    fun isChangedFrom(other: ExportSettings): Boolean = toJson() != other.toJson()

    /**
     * What to make of [board] by these settings: [files], which are those of the whole set where not said otherwise. How the house sees that
     * parts lie in their tapes is not known here, so [corrections] have to come from elsewhere.
     */
    fun choice(
        board: Board,
        files: Set<ExportKind> = this.files,
        corrections: List<PlacementCorrection> = emptyList(),
        looks: ExportLooks = ExportLooks(),
    ): ExportChoice {
        fun <T> T.where(kind: ExportKind): T? = takeIf { kind in files }
        val placed = placement.copy(corrections = corrections)
        // How long the dashes of a line are is for the board to say.
        val plot = gerbers.plot.copy(dashes = PlotOptions.of(board).dashes)
        return ExportChoice(
            gerbers = gerbers.copy(layers = LayerKind.layers(board, layers), plot = plot).where(ExportKind.GERBERS),
            drills = drills.where(ExportKind.DRILLS),
            ipc = ipc.where(ExportKind.IPC_2581),
            testNetlist = testNetlist.where(ExportKind.TEST_NETLIST),
            parts = parts.where(ExportKind.PARTS_LIST),
            placement = placed.where(ExportKind.PLACEMENT),
            placementDrawing = PlacementDrawing(placed, hasPartOutlines).where(ExportKind.PLACEMENT_DRAWING),
            boardDrawing = drawingForMaking(looks).where(ExportKind.DRAWING_FOR_MAKING),
            schematicDrawing = schematicPdf(looks).where(ExportKind.SCHEMATIC_PDF),
            layersDrawing = layersPdf(board, looks).where(ExportKind.LAYERS_PDF),
            model = model.where(ExportKind.MODEL),
            hasFolders = hasFolders,
        ).startingAt(start)
    }

    private fun drawingForMaking(looks: ExportLooks) = ExportChoice.drawingForMaking().copy(
        hasDrillMaps = drawing.hasHoles,
        hasStack = drawing.hasStack,
        drawingSheet = looks.boardSheet.takeIf { drawing.hasDrawingSheet },
    )

    private fun schematicPdf(looks: ExportLooks) = SchematicPdfOptions(
        looks.schematicColors.takeIf { pdf.isColored },
        pdf.hasPaperColor,
        pdf.paper,
        looks.schematicSheet.takeIf { pdf.hasDrawingSheet },
    )

    private fun layersPdf(board: Board, looks: ExportLooks) = BoardPdfOptions(
        BoardPage.each(board, LayerKind.layers(board, layers), pdf.mirrorsBack),
        onAllPages = listOf(Layer.EDGE_CUTS).filter { LayerKind.OUTLINE in layers },
        colors = looks.boardColors.takeIf { pdf.isColored },
        scale = if (pdf.fillsPaper) null else 1.0,
        holes = pdf.holes,
        drawingSheet = looks.boardSheet.takeIf { pdf.hasDrawingSheet },
    )

    companion object {
        private val WHOLE_SET = setOf(
            ExportKind.GERBERS,
            ExportKind.DRILLS,
            ExportKind.TEST_NETLIST,
            ExportKind.PARTS_LIST,
            ExportKind.PLACEMENT,
            ExportKind.DRAWING_FOR_MAKING,
        )
    }
}
