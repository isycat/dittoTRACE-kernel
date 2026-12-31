package dittotrace.board.files

import dittotrace.board.BoardLayers
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.Net
import dittotrace.board.Pad
import dittotrace.board.PadStack
import dittotrace.board.StackLayer
import dittotrace.board.StackSheet
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SaveBoardTest {
    private val boards = listOf(
        "issue18", "issue832", "issue2568", "issue5313", "issue5854", "issue6260", "issue6945", "issue7267",
        "padstacks", "padstacks_normal", "padstacks_complex", "issue5830", "issue22475/issue22475", "issue25265",
        "reference_images_load_save",
        "footprints_load_save",
        "groups_load_save",
        "tuning_generators_load_save",
        "graphics_load_save_v20240108",
        "component_classes", "api_kitchen_sink",
    )

    @Test
    fun savingAgainChangesNothing() {
        for (name in boards) {
            val board = kicadBoard(name)
            val first = writeBoard(board)
            val again = readBoard(first).value
            assertEquals(board.items.size, again.items.size, name)
            assertContentEquals(first, writeBoard(again), name)
        }
    }

    @Test
    fun teardropsHaveTheSameIdsEachTimeTheyAreRead() {
        fun ids() = kicadBoard("issue25580").all<Zone>().filter { it.teardrop != null }.map { it.id }
        assertTrue(ids().isNotEmpty())
        assertEquals(ids().size, ids().toSet().size)
        assertEquals(ids(), ids())
    }

    @Test
    fun theOrderOfTeardropsInAFileDoesNotDependOnTheirIds() {
        val board = kicadBoard("issue25580")
        val teardrops = ArrayList<Pair<Int, Zone>>()
        board.items.forEach { handle, item -> if (item is Zone && item.teardrop != null) teardrops += handle to item }
        assertTrue(teardrops.size > 1)
        teardrops.sortBy { it.second.id }
        val renamed = board.edited {
            teardrops.forEachIndexed { i, (handle, zone) ->
                set(
                    handle,
                    zone.copy(
                        id = Uuid(
                            0,
                            teardrops.size - i.toLong(),
                        ),
                    ),
                )
            }
        }
        // A file leaves the ids of teardrops out.
        assertContentEquals(writeBoard(board), writeBoard(renamed))
    }

    @Test
    fun itemsAtOnePlaceAreAllKept() {
        val graphic = Graphic(Figure.Segment(Point.ZERO, Point(5 * MM, 0)), Stroke(MM / 10))
        val lines = List(2) { BoardShape(Uuid.random(), graphic, Layer.FRONT_SILK) }
        assertEquals(2, saved(boardOf(*lines.toTypedArray())).items.size)
    }

    @Test
    fun namesThatAreTheSameNumberAreDifferentNames() {
        val board = kicadBoard("api_kitchen_sink")
        val zone = board.all<Zone>().first()
        val footprint = board.all<Footprint>().first { it.pads.isNotEmpty() }
        val pad = footprint.pads.first()
        val pads = listOf(pad.copy(number = "1"), pad.copy(id = Uuid.random(), number = "01"))
        val changed = board.edited {
            set(board.handles.getValue(zone.id), zone.copy(name = "Z1"))
            add(zone.copy(id = Uuid.random(), name = "Z01"))
            set(board.handles.getValue(footprint.id), footprint.copy(pads = pads + footprint.pads.drop(1)))
        }
        val again = saved(changed)
        assertTrue(again.all<Zone>().map { it.name }.containsAll(listOf("Z1", "Z01")))
        val numbers = assertNotNull(again.items[again.handles.getValue(footprint.id)] as? Footprint).pads.map { it.number }
        assertEquals(footprint.pads.size + 1, numbers.size)
        assertTrue(numbers.containsAll(listOf("1", "01")))
    }

    @Test
    fun filledZonesKeepWhatIsOnEachLayer() {
        val path = "plugins/kicad_sexpr/Issue19775_ZoneLayers"
        for (board in listOf(kicadBoard("$path/LayerWildcard"), saved(kicadBoard("$path/LayerEnumerate")))) {
            val zone = board.only<Zone>()
            for (layer in listOf(Layer.FRONT_COPPER, Layer.BACK_COPPER)) {
                assertContains(zone.layers, layer)
                assertFalse(zone.fills.getValue(layer).polygons.isEmpty())
            }
        }
        assertContains(saved(kicadBoard("$path/LayerEnumerate")).only<Zone>().hatchOffsets, Layer.FRONT_COPPER)
    }

    @Test
    fun zonesWithoutAnOutlineAreLeftOut() {
        assertNotNull(kicadBoard("plugins/kicad_sexpr/Issue23125_EmptyZone/EmptyZone").only<Zone>().outline)
    }

    @Test
    fun numbersCanHaveExponents() {
        val arc = kicadBoard("plugins/kicad_sexpr/ScientificNotation").only<BoardShape>().figure as Figure.Arc
        assertEquals(Point(4_170_000, -45), arc.mid)
    }

    @Test
    fun repeatedLayersOfAStackupAreLeftOut() {
        val path = "plugins/kicad_sexpr"
        val corrupted = assertNotNull(kicadBoard("$path/Issue23625_CorruptedStackup/corrupted_stackup").setup.stackup)
        assertTrue(corrupted.layers.size in 1..128)
        val repeated = assertNotNull(kicadBoard("$path/Issue24133_DuplicatedStackup/duplicated_stackup").setup.stackup)
        assertEquals(9, repeated.layers.size)
        assertEquals(1_600_000, repeated.thickness)
    }

    @Test
    fun sheetsOfNoStatedMaterialKeepTheirValues() {
        val board = kicadBoard("issue22794")
        val stackup = assertNotNull(board.setup.stackup)
        val mask = StackSheet(StackLayer.MASK_THICKNESS, StackLayer.NOT_SPECIFIED, epsilon = 3.8, lossTangent = 0.025)
        val core = StackSheet(200_000, StackLayer.NOT_SPECIFIED, epsilon = 3.0, lossTangent = 0.004, frequency = 10e9)
        val layers = stackup.layers.map {
            when (it.kind) {
                StackLayer.Kind.SOLDER_MASK -> it.copy(sheets = listOf(mask))
                StackLayer.Kind.DIELECTRIC -> it.copy(sheets = listOf(core))
                else -> it
            }
        }
        val again = saved(board.copy(setup = board.setup.copy(stackup = stackup.copy(layers = layers)))).setup.stackup
        for (layer in assertNotNull(again).layers) {
            val sheet = layer.sheets.single()
            val expected = when (layer.kind) {
                StackLayer.Kind.SOLDER_MASK -> mask
                StackLayer.Kind.DIELECTRIC -> core
                else -> continue
            }
            assertEquals(expected.epsilon, sheet.epsilon)
            assertEquals(expected.lossTangent, sheet.lossTangent)
            if (layer.hasFrequency) assertEquals(expected.frequency, sheet.frequency)
            assertTrue(sheet.material in setOf("", StackLayer.NOT_SPECIFIED))
        }
    }

    @Test
    fun layersKeepTheNamesOfTheUser() {
        val layers = saved(kicadBoard("issue3812")).layers
        val names = listOf(Layer.FRONT_COPPER, Layer.IN_1, Layer.inner(2), Layer.BACK_COPPER).map { layers.name(it) }
        assertEquals(listOf("Top_layer", "GND_layer", "VDD_layer", "Bottom_layer"), names)
    }

    @Test
    fun kicadKnowsGroundLayersAsLayersForPower() {
        val board = kicadBoard("issue3812")
        val ground = board.copy(layers = board.layers.copy(uses = board.layers.uses + (Layer.IN_1 to BoardLayers.Use.GROUND)))
        assertEquals(BoardLayers.Use.POWER, saved(ground).layers.use(Layer.IN_1))
    }

    @Test
    fun theLastNetOfAPadCounts() {
        val board = readText(
            boardText(
                """(net 0 "") (net 1 "known") (footprint "net-test" (layer "F.Cu") (at 10 10)
                    (pad "1" smd rect (at 0 0) (size 1 1) (layers "F.Cu") (net 1 "known") (net 99 "new"))
                    (pad "2" smd rect (at 2 0) (size 1 1) (layers "F.Cu") (net 99 "new")))""",
                version = 20241229,
            ),
        )
        assertEquals(listOf("new", "new"), board.only<Footprint>().pads.map { board.nets.name(it.net) })
    }

    @Test
    fun chainsKeepTheirNetsAndEnds() {
        val plain = readText(
            boardText(
                """(footprint "a" (layer "F.Cu") (at 0 0) (pad "1" smd rect (at 0 0) (size 1 1) (layers "F.Cu") (net "one")))
                    (footprint "b" (layer "F.Cu") (at 9 0) (pad "1" smd rect (at 0 0) (size 1 1) (layers "F.Cu") (net "two")))
                    (segment (start 0 5) (end 1 5) (width 0.2) (layer "F.Cu") (net "clock"))""",
            ),
        )
        val (first, last) = plain.all<Footprint>().map { it.pads.single().id }
        val nets = plain.nets.edited {
            for (name in listOf("one", "two")) set(named(name), Net(name, "SIG", first, last))
            set(named("clock"), Net("clock", "CLK_REF"))
        }
        val board = saved(plain.copy(nets = nets))
        val chains = board.nets.table.items.filter { it.name.isNotEmpty() }.associateBy { it.name }
        assertEquals(mapOf("one" to "SIG", "two" to "SIG", "clock" to "CLK_REF"), chains.mapValues { it.value.chain })
        for (name in listOf("one", "two")) assertEquals(first to last, chains.getValue(name).let { it.firstEnd to it.lastEnd })
    }

    @Test
    fun netsCanHaveNamesThatAreNumbers() {
        val board = kicadBoard("c4_motherboard")
        val pad = board.all<Footprint>().single { it.reference == "VRM901" }.pads.single { it.number == "B8" }
        assertEquals("+12", board.nets.name(pad.net))
    }

    @Test
    fun placedFootprintsKeepTheirPlace() {
        val board = saved(kicadBoard("footprints_load_save"))
        val first = board.item("898cf321-03c7-40bb-8d78-4bc5e52986c2") as Footprint
        val second = board.item("0775cd70-2e84-4592-a160-456c37a8f4f6") as Footprint
        assertEquals(Point(100 * MM, 80 * MM), first.at)
        assertEquals(Point(100 * MM, 100 * MM), second.at)
        assertEquals(listOf(false, true), listOf(first.isLocked, second.isLocked))
    }

    @Test
    fun picturesKeepTheirPlaceAndSize() {
        val board = saved(kicadBoard("reference_images_load_save"))
        val expected = listOf(
            Triple("7dde345e-020a-4fdd-af77-588b452be5e0", 46, 1.0),
            Triple("e4fd52dd-1d89-4c43-b621-aebfc9788d5c", 65, 1.0),
            Triple("d402397e-bce0-4cae-a398-b5aeef397e87", 90, 2.0),
        )
        for ((id, y, scale) in expected) {
            val picture = board.item(id) as BoardPicture
            assertEquals(Point(100 * MM, y * MM), picture.at)
            assertEquals(scale, picture.scale, 1e-6)
            assertEquals(y == 65, picture.isLocked)
        }
    }

    @Test
    fun hiddenTextOfAFootprintKeepsItsName() {
        val id = Uuid.parse("bd990908-8def-4f9e-8ae6-da94382fc2d0")
        val field = kicadBoard("issue18878").all<Footprint>().flatMap { it.fields }.single { it.text.id == id }
        assertEquals("FP:R1206", field.value)
    }

    @Test
    fun legacyFilesOfOneModuleAreRead() {
        assertTrue(kicadFootprint("pcbnew/legacy_module/Crystal_SMD_HC49-US").pads.isNotEmpty())
    }

    @Test
    fun oldFootprintsWithoutKindAreForHoles() {
        fun mounting(head: String) = readFootprint("($head (layer F.Cu))".encodeToByteArray()).value.mounting
        assertEquals(Footprint.Mounting.THROUGH_HOLE, mounting("module Old"))
        assertEquals(null, mounting("footprint \"New\" (version 20240108) (generator \"pcbnew\")"))
    }

    @Test
    fun padsSayTheirMaskOnlyWhereItDiffers() {
        val board = kicadBoard("api_kitchen_sink")
        val pad = board.all<Footprint>().flatMap { it.pads }.first { it.kind == Pad.Kind.PLATED_HOLE }
        val footprint = board.all<Footprint>().first().copy(pads = listOf(pad), drawings = emptyList(), zones = emptyList())
        val via = Via(Uuid.random(), Point.ZERO, pad.stack.copy(shapes = pad.stack.shapes))

        fun text(hasMask: Boolean?): String {
            fun stack(it: PadStack) = it.copy(front = it.front.copy(hasMask = hasMask), back = it.back.copy(hasMask = hasMask))
            val items = boardOf(footprint.copy(pads = listOf(pad.copy(stack = stack(pad.stack)))), via.copy(stack = stack(via.stack)))
            return writeBoard(items).decodeToString().substringAfter("(footprint")
        }
        assertFalse("(tenting" in text(null))
        assertEquals(2, text(false).split("(tenting").size - 1)
        assertEquals(2, text(true).split("(tenting").size - 1)
    }

    @Test
    fun onlyGroupsWithMembersAreSaved() {
        val track = TrackSegment(Uuid.random(), Point.ZERO, Point(MM, 0), MM / 4, Layer.FRONT_COPPER)
        val single = Group(Uuid.random(), "one", listOf(track.id))
        val again = saved(boardOf(track, single, Group(Uuid.random(), "none", emptyList())))
        assertEquals(single, again.only<Group>())
    }
}
