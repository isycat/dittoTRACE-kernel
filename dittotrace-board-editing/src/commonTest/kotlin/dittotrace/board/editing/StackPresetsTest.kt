package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardLayers
import dittotrace.board.Group
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.StackLayer
import dittotrace.board.Stackup
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.geometry.Point
import dittotrace.model.Document
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val MM = 1_000_000

class StackPresetsTest {
    private val random = Random(1)

    private fun newId() = Uuid.random(random)

    private fun preset(name: String) = assertNotNull(StackPresets.none()[name], name).settings

    private val two = preset("dittoTRACE, 2 layers, 1.6 mm")
    private val four = preset("LCSC, 4 layers, 1.6 mm")
    private val six = preset("PCBWay, 6 layers, 1.6 mm")

    private fun board(copper: Int, vararg items: BoardItem) =
        Board(layers = BoardLayers(LayerSet.copper(copper) or LayerSet.TECHNICAL)).edited { items.forEach(::add) }

    private fun track(layer: Layer) = TrackSegment(newId(), Point.ZERO, Point(MM, 0), MM / 5, layer)

    private fun via(first: Layer, last: Layer, kind: Via.Kind) = Via(newId(), Point.ZERO, PadStack(PadShape()), kind, first, last)

    private fun zone(layers: List<Layer>) = Zone(newId(), null, LayerSet.of(layers))

    private fun Board.with(settings: StackSettings, removesItems: Boolean = false) =
        assertIs<Outcome.Done<Board>>(ChangeStack(settings, removesItems).applyTo(this)).design

    @Test
    fun theShippedStacksAreAsTheMakersListThem() {
        assertEquals(
            listOf(
                "dittoTRACE, 2 layers, 1.6 mm" to 1_580_000,
                "dittoTRACE, 4 layers, 1.6 mm" to 1_540_000,
                "LCSC, 4 layers, 1.6 mm" to 1_606_200,
                "LCSC, 6 layers, 1.6 mm" to 1_574_400,
                "PCBWay, 4 layers, 1.6 mm" to 1_561_000,
                "PCBWay, 6 layers, 1.6 mm" to 1_504_000,
            ),
            StackPresets.shipped.map { it.name to board(2).with(it.settings).setup.thickness },
        )
        val layers = board(4).with(four).stackup.layers.filter {
            it.kind == StackLayer.Kind.COPPER || it.kind == StackLayer.Kind.DIELECTRIC
        }
        assertEquals(listOf(35_000, 210_400, 15_200, 1_065_000, 15_200, 210_400, 35_000), layers.map { it.thickness })
        assertEquals(listOf("prepreg", "core", "prepreg"), layers.filter { it.kind == StackLayer.Kind.DIELECTRIC }.map { it.typeName })
    }

    @Test
    fun choosingAPresetIsOneStepAndKeepsColoursAndTheFinish() {
        val usual = Stackup.usual(board(2).layers.enabled)
        val green = usual.copy(
            layers = usual.layers.map {
                if (it.layer ==
                    Layer.FRONT_MASK
                ) {
                    it.copy(sheets = it.sheets.map { s -> s.copy(color = "Green") })
                } else {
                    it
                }
            },
            finish = "ENIG",
        )
        val start = board(2, track(Layer.FRONT_COPPER)).let { it.copy(setup = it.setup.copy(stackup = green)) }
        val document = Document(start)
        document.run(ChangeStack(six))
        assertEquals(LayerSet.copper(6), document.current.layers.enabled.copper)
        assertEquals("ENIG", document.current.stackup.finish)
        assertEquals("Green", document.current.stackup.layers.single { it.layer == Layer.FRONT_MASK }.sheets.single().color)
        assertEquals(six, StackSettings.of(document.current))
        assertEquals(1, document.undoable.size)
        document.undo()
        assertSame(start, document.current)
    }

    @Test
    fun aStackIsKnownFromAFileAndToldFromOneThatWasChanged() {
        for (preset in StackPresets.shipped) {
            val board = readBoard(writeBoard(board(2).with(preset.settings))).value
            assertEquals(preset.settings, StackSettings.of(board), preset.name)
            assertSame(board, board.with(preset.settings))
            val layers = board.stackup.layers.map {
                if (it.kind == StackLayer.Kind.COPPER) it.copy(sheets = it.sheets.map { s -> s.copy(thickness = 70_000) }) else it
            }
            val changed = board.copy(setup = board.setup.copy(stackup = board.stackup.copy(layers = layers)))
            assertNotEquals(preset.settings, StackSettings.of(changed), preset.name)
        }
    }

    @Test
    fun layersWithSomethingOnThemOnlyGoWhereThatIsSaid() {
        val inner = track(Layer.IN_1)
        val group = Group(newId(), "pair", listOf(inner.id))
        val ends = via(Layer.FRONT_COPPER, Layer.IN_2, Via.Kind.BLIND)
        val area = zone(listOf(Layer.FRONT_COPPER, Layer.IN_1))
        val front = track(Layer.FRONT_COPPER)
        val through = via(Layer.FRONT_COPPER, Layer.BACK_COPPER, Via.Kind.THROUGH)
        val start = board(4, inner, group, ends, area, front, through)
        fun handles(vararg items: BoardItem) = items.map { start.handles.getValue(it.id) }.toSet()

        val loss = start.lossWith(two)
        assertEquals(LayerLoss(listOf(Layer.IN_1, Layer.IN_2), handles(inner, ends), handles(area)), loss)
        assertEquals((loss.whole + loss.partly).sorted(), assertIs<Outcome.Refused>(ChangeStack(two).applyTo(start)).items)

        val document = Document(start)
        document.run(ChangeStack(two, removesItems = true))
        val left = document.current
        assertEquals(setOf(area.id, front.id, through.id), left.handles.keys)
        assertEquals(LayerSet.of(Layer.FRONT_COPPER), left.items[left.handles.getValue(area.id)].layers)
        assertEquals(LayerSet.copper(2), left.layers.enabled.copper)
        document.undo()
        assertSame(start, document.current)
    }

    @Test
    fun emptyLayersGoWithoutAsking() {
        val passing = via(Layer.FRONT_COPPER, Layer.IN_1, Via.Kind.BLIND)
        val start = board(6, track(Layer.IN_1), track(Layer.IN_2), passing)
        assertEquals(listOf(Layer.inner(3), Layer.inner(4)), start.lossWith(four).layers)
        assertTrue(start.lossWith(four).isEmpty)
        assertEquals(3, start.with(four).handles.size)
        // More layers never cost anything.
        assertEquals(LayerLoss(emptyList(), emptySet(), emptySet()), start.with(four).lossWith(six))
    }

    @Test
    fun ownStacksAreReadAsTheyWereWritten() {
        val own = four.copy(frontMask = 20_000, dielectrics = four.dielectrics.map { it.copy(sheets = it.sheets + it.sheets) })
        val presets = StackPresets.none().withNew("Thick", own).withNew("One layer", StackSettings(listOf(70_000), emptyList()))
        assertEquals("LCSC, 4 layers, 1.6 mm 2", presets.nameForCopy("LCSC, 4 layers, 1.6 mm"))
        val read = assertNotNull(StackPresets.read(presets.write()))
        assertEquals(presets.own, read.own)
        assertEquals(own, StackSettings.of(board(2).with(own)))
        val broken = presets.write().replaceFirst("\"dielectrics\": [", "\"dielectrics\": [1, ")
        assertEquals(listOf("Thick"), assertNotNull(StackPresets.read(broken)).unreadable)
    }
}
