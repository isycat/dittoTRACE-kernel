package dittotrace.board.files

import dittotrace.board.Board
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.ReferencePoint
import dittotrace.board.TrackSegment
import dittotrace.board.TurnOver
import dittotrace.board.Zone
import dittotrace.board.flipped
import dittotrace.board.rescaled
import dittotrace.drawing.Figure
import dittotrace.drawing.PictureDensity
import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.geometry.forgetArcs
import dittotrace.geometry.simplify
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What users reported about single items. */
class KnownItemsTest {
    private val random = Random(1)

    @Test
    fun arcsThatDoNotTurnAreLines() {
        assertIs<Figure.Segment>(kicadBoard("issue25650/issue25650").only<BoardShape>().figure)
        val track = kicadBoard("plugins/allegro/boards/VCU118_REV2-0/8851_HW-U1-VCU118_REV2-0_071417")
            .item("945ee847-b394-409c-b580-2568b3573ad8")
        assertEquals(Point(81_471_125, -136_690_775), assertIs<TrackSegment>(track).start)
    }

    @Test
    fun groupsAreNotInEachOther() {
        fun id(number: Int) = "00000000-0000-0000-0000-00000000000$number"
        fun groups(vararg members: List<Int>) = members.withIndex().joinToString(" ") { (i, inside) ->
            "(group \"\" (uuid \"${id(i)}\") (members ${inside.joinToString(" ") { "\"${id(it)}\"" }}))"
        }
        val lines = (5..9).joinToString(" ") { "(gr_line (start 0 0) (end $it 0) (layer \"F.SilkS\") (uuid \"${id(it)}\"))" }
        for (nested in listOf(
            groups(listOf(5, 1), listOf(6, 0)),
            groups(listOf(5, 1), listOf(6), listOf(7, 4), listOf(8, 2), listOf(9, 3)),
        )) {
            val board = readText(boardText("$lines $nested"))
            val owners = board.all<Group>().flatMap { group -> group.members.map { it to group.id } }.toMap()
            for (group in board.all<Group>()) {
                assertTrue(generateSequence(group.id) { owners[it] }.take(10).toList().size < 6)
            }
            fun Board.members() = all<Group>().associate { it.id to it.members.toSet() }
            assertEquals(board.members(), saved(board).members())
        }
    }

    @Test
    fun padsNotForPartsStayOnTheirInnerLayer() {
        val pad = Pad(
            Uuid.random(random),
            "1",
            Pad.Kind.NOT_PART,
            Point.ZERO,
            PadStack(PadShape(PadShape.Kind.RECTANGLE, Point(MM, MM))),
            LayerSet.of(Layer.inner(1)),
        )
        val footprint = Footprint(
            Uuid.random(random),
            LibraryId("", "f"),
            Layer.FRONT_COPPER,
            pads = listOf(pad),
            stackup = LayerSet.copper(4),
        )
        val loaded = saved(footprint).pads.single()
        assertEquals(listOf(pad.kind, pad.layers, pad.stack.drill), listOf(loaded.kind, loaded.layers, loaded.stack.drill))
    }

    @Test
    fun picturesAreTurnedOverInPlace() {
        val board = kicadBoard("reference_images_load_save")
        val picture = board.item("7dde345e-020a-4fdd-af77-588b452be5e0") as BoardPicture
        for (flip in Flip.entries) {
            val turn = TurnOver(flip, board.layers.copperCount)
            val turned = picture.flipped(picture.at, turn) as BoardPicture
            assertEquals(turn.of(picture.layer) to picture.at, turned.layer to turned.at)
            assertEquals(picture, turned.flipped(picture.at, turn))
        }
    }

    @Test
    fun arcsThatWereMadeCornersStayCorners() {
        val board = kicadBoard("issue23053/issue23053")
        val footprint = board.all<Footprint>().first { it.drawings.any { drawing -> hasArcs(drawing) } }
        val index = footprint.drawings.indexOfFirst(::hasArcs)
        val shape = footprint.drawings[index] as BoardShape
        val line = (shape.figure as Figure.Polygon).line.copy().also { it.forgetArcs() }
        val flat = shape.copy(graphic = shape.graphic.copy(figure = Figure.Polygon(line)))
        val changed = board.edited {
            set(board.handles.getValue(footprint.id), footprint.copy(drawings = footprint.drawings.map { if (it === shape) flat else it }))
        }
        val loaded = (saved(changed).item("${footprint.id}") as Footprint).drawings.first { it.id == shape.id }
        assertEquals(emptyList(), ((loaded as BoardShape).figure as Figure.Polygon).line.arcs)
    }

    @Test
    fun polygonsAreSimplifiedByATolerance() {
        val lines = kicadBoard("issue22597/issue22597").all<BoardShape>().mapNotNull { (it.figure as? Figure.Polygon)?.line }.toList()
        val plain = lines.single { it.arcs.isEmpty() }
        val curved = lines.single { it.arcs.size == 4 }
        assertEquals(164, plain.size)
        assertTrue(plain.copy().also { it.simplify(2_000_000) }.size <= 20)
        assertEquals(4, curved.copy().also { it.simplify(2_000_000) }.arcs.size)
    }

    @Test
    fun trianglesCoverTheFillsOfZones() {
        val names = listOf(
            "issue2568", "issue5313", "issue5320", "issue5567", "issue5830", "issue6039", "issue6260", "issue7086", "issue14294",
            "issue17559", "bad_triangulation_case",
        )
        for (name in names) {
            for (fill in kicadBoard(name).all<Zone>().filter { it.rule == null }.flatMap { it.fills.values }) {
                assertEquals(fill.polygons.area, fill.polygons.triangles.sumOf { it.area }, 1e9, name)
            }
        }
    }

    @Test
    fun textsOfAScaledFootprintKeepTheirOwnSize() {
        val board = kicadBoard("issue18")
        val part = board.all<Footprint>().first()
        val small = part.rescaled(part.at, 1.0 / 3, 1.0 / 3)
        val read = saved(board.edited { set(board.handles.getValue(part.id), small) }).item(part.id.toString()) as Footprint
        assertEquals(1.0 / 3, read.transform.scaleX, 1e-6)
        assertEquals(part.fields.map { it.text.content.format }, read.fields.map { it.text.content.format })
    }

    @Test
    fun aPointInATurnedAndScaledFootprintStaysThere() {
        val at = Point(55 * MM, 52 * MM)
        val part =
            Footprint(Uuid.random(), LibraryId("", "U"), Layer.FRONT_COPPER, Transform(Point(50 * MM, 50 * MM), Angle(30.0), 2.0, 1.5))
        val point = ReferencePoint(Uuid.random(), part.transform.undo(at), Layer.FRONT_COPPER)
        val read = saved(boardOf(part.copy(points = listOf(point)))).only<Footprint>()
        assertEquals(point.at, read.points.single().at)
        assertEquals(part.transform, read.transform)
    }

    @Test
    fun picturesOfOlderFilesGrowByTheirRoundedDensity() {
        val id = "d402397e-bce0-4cae-a398-b5aeef397e87"
        val text = writeBoard(kicadBoard("reference_images_load_save")).decodeToString()
        fun scale(version: String) = readBoard(text.replaceFirst(Regex("version \\d+"), "version $version").encodeToByteArray())
            .value.let { it.item(id) as BoardPicture }
        val (new, old) = scale("20261217") to scale("20260512")
        val density = PictureDensity.of(new.image.array)
        assertEquals(2.0, new.scale, 1e-6)
        assertEquals(2.0 * density.perInch / density.perInchOfWholePixels, old.scale, 1e-6)
    }

    private fun hasArcs(item: Any) = ((item as? BoardShape)?.figure as? Figure.Polygon)?.line?.arcs?.isNotEmpty() == true
}
