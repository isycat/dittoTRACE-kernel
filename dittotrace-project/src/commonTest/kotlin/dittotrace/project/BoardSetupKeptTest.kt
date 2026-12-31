package dittotrace.project

import dittotrace.board.BoardSetup
import dittotrace.board.DielectricModel
import dittotrace.board.Footprint
import dittotrace.board.StackLayer
import dittotrace.board.StackSheet
import dittotrace.board.Stackup
import dittotrace.board.ViaFinish
import dittotrace.board.project.BoardDefaults
import dittotrace.board.project.Restyled
import dittotrace.board.sync.BoardUpdateOptions
import dittotrace.files.Json
import dittotrace.files.KicadFormat
import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MASK_TO_COPPER = "board.design_settings.rules.solder_mask_to_copper_clearance"

private val DASHES = setOf("dashed_line_dash_ratio", "dashed_line_gap_ratio")

/** Four layers of copper, with print, paste and mask on both sides. */
private const val BOARD =
    """(kicad_pcb (version 20241229) (generator "t") (general (thickness 1.6)) (paper "A4") (layers (0 "F.Cu" signal) (4 "In1.Cu" signal)
      (6 "In2.Cu" signal) (2 "B.Cu" signal) (13 "F.Paste" user) (15 "B.Paste" user) (5 "F.SilkS" user) (7 "B.SilkS" user)
      (1 "F.Mask" user) (3 "B.Mask" user) (25 "Edge.Cuts" user) (35 "F.Fab" user)))"""

/** Changes all that a board says of its stack and its finish, and holds what comes back from each kind of file to that. */
class BoardSetupKeptTest {
    private fun changed(layer: StackLayer): StackLayer {
        val sheet = layer.sheets.first()
        val other = when (layer.kind) {
            StackLayer.Kind.COPPER -> listOf(StackSheet(thickness = 70_000))
            StackLayer.Kind.SOLDER_PASTE -> layer.sheets
            StackLayer.Kind.SILKSCREEN -> listOf(sheet.copy(material = "Direct Printing", color = "Yellow"))
            StackLayer.Kind.SOLDER_MASK -> listOf(
                sheet.copy(thickness = 20_000, material = "Dry Film", color = "Purple", epsilon = 3.6, lossTangent = 0.01),
            )
            StackLayer.Kind.DIELECTRIC -> listOf(
                StackSheet(1_200_000, "PTFE", "Aluminum", true, 2.2, 0.001, 2.5e9, DielectricModel.DJORDJEVIC_SARKAR),
                StackSheet(100_000, "Kapton", "Natural", false, 3.2, 0.004, 1e10, DielectricModel.CONSTANT),
            )
        }
        val name = if (layer.kind == StackLayer.Kind.DIELECTRIC) "prepreg" else layer.typeName
        return layer.copy(typeName = name, sheets = other)
    }

    private fun changed(setup: BoardSetup, stack: Stackup) = setup.copy(
        thickness = 1_440_000,
        stackup = Stackup(stack.layers.map(::changed), "ENEPIG", true, Stackup.EdgeConnector.BEVELLED, hasEdgePlating = true),
        maskExpansion = 51_000,
        minMaskWidth = 110_000,
        pasteMargin = -21_000,
        pasteMarginRatio = -0.05,
        allowsMaskBridges = true,
        vias = ViaFinish(hasFrontMask = false, hasBackMask = true, isFilled = true),
        plotting = setup.plotting + mapOf("dashed_line_dash_ratio" to "9.5", "dashed_line_gap_ratio" to "4"),
    )

    /** A board with another setup, and that setup. */
    private fun project(): Pair<Project, BoardSetup> {
        val files = directory("amp.kicad_pro" to SETTINGS, "amp.kicad_sch" to SCHEMATIC, "amp.kicad_pcb" to BOARD)
        val project = importKicadProject(files, "amp.kicad_pro").project
        val board = project.head.boards.first()
        val content = project.readBoard(board)
        val stack = Stackup.usual(content.layers.enabled, content.setup.thickness)
        val setup = changed(content.setup, stack)
        val settings = project.boardSettings(board).with(MASK_TO_COPPER, Json.Number("0.03"))
        return project.withBoard(board, content.copy(setup = setup)).withBoardSettings(board, settings) to setup
    }

    private fun Project.setup() = readBoard(head.boards.first()).setup

    /** What files say. KiCad also writes how the board was last plotted, and the number of a dielectric means nothing for others. */
    private fun BoardSetup.said() = copy(
        plotting = plotting.filterKeys(DASHES::contains),
        stackup = stackup?.run { copy(layers = layers.map { if (it.kind == StackLayer.Kind.DIELECTRIC) it else it.copy(dielectric = 1) }) },
    )

    private fun Project.maskToCopper() = boardSettings(head.boards.first()).number(MASK_TO_COPPER)

    @Test
    fun theWholeStackAndFinishAreKept() {
        val (project, setup) = project()
        val taken = project.toKicad(KicadFormat.KICAD_11).files
        val ways = mapOf(
            "one file" to Project.read(project.toFile()),
            "directory" to openProject(MemoryDirectory(project.toDirectory())).project,
            "KiCad 11" to importKicadProject(MemoryDirectory(taken), "amp.kicad_pro").project,
        )
        for ((way, after) in ways) {
            assertEquals(setup.said(), after.setup().said(), way)
            assertEquals(0.03, after.maskToCopper(), way)
        }
    }

    @Test
    fun onlyFrequenciesAreLostInKicad10() {
        val (project, setup) = project()
        val exported = project.toKicad(KicadFormat.KICAD_10)
        val after = importKicadProject(MemoryDirectory(exported.files), "amp.kicad_pro").project
        assertEquals(setup.said().withoutFrequencies(), after.setup().said().withoutFrequencies())
        assertEquals(0.03, after.maskToCopper())
        assertTrue(exported.notCarried.isNotEmpty())
    }

    private fun BoardSetup.withoutFrequencies() = copy(
        stackup = stackup?.run {
            copy(layers = layers.map { it.copy(sheets = it.sheets.map { it.copy(frequency = 0.0, model = DielectricModel.CONSTANT) }) })
        },
    )

    /** KiCad takes no for an answer where a file doesn't say whether new texts stay upright. */
    @Test
    fun kicadIsToldThatTextsStayUpright() {
        val project = amp()
        val board = project.head.boards.first()
        val name = { of: String -> "board.design_settings.defaults.${of}_text_upright" }
        val changed = project.withBoardSettings(board, project.boardSettings(board).with(name("fab"), Json.Flag(false)))
        val file = changed.toKicad(KicadFormat.KICAD_10).files.entries.single { it.key.endsWith(".kicad_pro") }.value
        val said = Json.parse(file.decodeToString()) as Json.Object
        val expected = mapOf("silk" to true, "copper" to true, "fab" to false, "other" to true)
        assertEquals(expected.mapValues { Json.Flag(it.value) }, expected.keys.associateWith { said[name(it)] })
    }

    @Test
    fun partsThatAreAddedTakeTheLooksOfTheBoard() {
        val plain = amp()
        val board = plain.head.boards.first()
        val settings = BoardDefaults(restyled = setOf(Restyled.FIELDS)).run {
            copy(texts = texts.mapValues { (_, text) -> text.copy(size = Point(700_000, 800_000)) })
        }.putInto(plain.boardSettings(board))
        val project = plain.withBoardSettings(board, settings)
        fun sizes(options: BoardUpdateOptions) = project.updated(project.source(), FOOTPRINTS, options).values.single().board
            .all<Footprint>().map { it.fields.first().text.content.format.size }.toSet()
        assertEquals(setOf(Point(700_000, 800_000)), sizes(BoardUpdateOptions()))
        assertTrue(Point(700_000, 800_000) !in sizes(BoardUpdateOptions(stylesFootprints = false)))
    }
}
