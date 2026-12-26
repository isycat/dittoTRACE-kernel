package dittotrace.board.files

import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.FootprintDifference.What
import dittotrace.board.Pad
import dittotrace.board.PadPrimitive
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.RuleArea
import dittotrace.board.TurnOver
import dittotrace.board.Zone
import dittotrace.board.ZoneStyle
import dittotrace.board.differences
import dittotrace.board.flipped
import dittotrace.board.rescaled
import dittotrace.board.rotated
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** In what footprints of a board are not as those of the library. */
class FootprintComparisonTest {
    private fun Footprint.differsIn(library: Footprint, copper: Int = 4) =
        differences(library, LayerSet.copper(copper) or (LayerSet.ALL - LayerSet.ALL_COPPER), withOverrides = false).map { it.what }

    private fun line(vararg places: Pair<Int, Int>) = Polyline(places.map { (x, y) -> Point(x, y) }, closed = true)

    private fun square(at: Int, size: Int) = line(at to at, at + size to at, at + size to at + size, at to at + size)

    private fun area(vararg holes: Polyline) = Zone(
        Uuid.random(),
        Polygon(mutableListOf(square(0, 10 * MM), *holes)),
        LayerSet.ALL_COPPER,
        rule = RuleArea(),
    )

    private fun shape(figure: Figure, layer: Layer = Layer.FRONT_SILK) = BoardShape(Uuid.random(), Graphic(figure, Stroke(MM / 20)), layer)

    private fun footprint(zones: List<Zone> = emptyList(), shapes: List<BoardShape> = emptyList(), pads: List<Pad> = emptyList()) =
        Footprint(Uuid.random(), LibraryId("", "Part"), Layer.FRONT_COPPER, drawings = shapes, zones = zones, pads = pads)

    @Test
    fun aFootprintTurnedOverIsStillThatOfTheLibrary() {
        val footprints = listOf("issue18", "issue24340/issue24340").flatMap { kicadBoard(it).all<Footprint>() }
        for (footprint in footprints) {
            for (flip in Flip.entries) {
                val back = footprint.flipped(Point(MM, 7), TurnOver(flip, 2))
                assertEquals(emptyList(), back.differsIn(footprint, 2), footprint.source.name)
                assertEquals(emptyList(), back.flipped(footprint.at, TurnOver(Flip.TOP_BOTTOM, 2)).differsIn(footprint, 2))
            }
        }
    }

    @Test
    fun theHolesOfAreasCount() {
        val one = footprint(listOf(area(square(2 * MM, MM))))
        assertEquals(emptyList(), one.differsIn(footprint(listOf(area(square(2 * MM, MM))))))
        assertEquals(listOf(What.ZONES), one.differsIn(footprint(listOf(area(square(6 * MM, MM))))))
        val half = MM / 2
        val odd = listOf(4 to 4, 5 to 4, 6 to 4, 6 to 5, 6 to 6, 5 to 6, 4 to 6, 4 to 5).map { (x, y) -> x * half to y * half }
        val twoHoles = footprint(listOf(area(square(2 * MM, MM), square(6 * MM, MM))))
        assertEquals(listOf(What.ZONES), twoHoles.differsIn(footprint(listOf(area(line(*odd.toTypedArray()))))))
    }

    @Test
    fun areasOfALibraryAreFoundInAnyOrder() {
        val library = kicadFootprint("pcbnew/library_parity_zones.pretty/Abracon_PRO-OB-471")
        assertEquals(emptyList(), library.differsIn(library))
        fun Footprint.with(id: String, change: (Zone) -> Zone) =
            copy(zones = zones.map { if (it.id == Uuid.parse(id)) change(it) else it }).also { check(it.zones != zones) }
        val hatched = library.with("4632116b-41fb-4005-878c-ee97eabb0c16") { it.copy(style = it.style.copy(edge = ZoneStyle.Edge.PLAIN)) }
        assertEquals(emptyList(), hatched.differsIn(library))
        val narrow = library.zones.indexOfFirst { Layer.IN_2 in it.layers }
        val turned = library.zones.mapIndexed { i, zone ->
            if (i == narrow) zone.copy(layers = LayerSet.of(zone.layers.filterNot { it.isInnerCopper }) + Layer.IN_1) else zone
        }.reversed()
        assertEquals(emptyList(), hatched.differsIn(library.copy(zones = turned)))
        val placing = library.with("33929906-beb5-4b1a-bfac-5c7e2f6e8f1c") { it.copy(rule = it.rule?.copy(placesFootprints = true)) }
        assertEquals(listOf(What.ZONES), placing.differsIn(library))
        assertEquals(listOf(What.ZONE_COUNT), library.differsIn(library.copy(zones = library.zones.dropLast(1))))
    }

    @Test
    fun areasOnLayersThatTheBoardHasNotAreTheSame() {
        val few = area().copy(layers = LayerSet.of(listOf(Layer.FRONT_COPPER, Layer.BACK_COPPER, Layer.IN_1)))
        val library = footprint(listOf(area(), few.copy(rule = RuleArea(forbidsFills = true))))
        assertEquals(emptyList(), library.differsIn(library, 2))
        val trimmed = library.copy(zones = library.zones.map { it.copy(layers = it.layers and LayerSet.copper(2)) })
        assertEquals(emptyList(), trimmed.differsIn(library, 2))
    }

    @Test
    fun theCornersOfRectanglesCount() {
        fun rectangle(radius: Int) = Figure.Rectangle(Point.ZERO, Point(4 * MM, 2 * MM), radius)
        fun drawn(radius: Int) = footprint(shapes = listOf(shape(rectangle(radius))))
        assertEquals(emptyList(), drawn(MM / 10).differsIn(drawn(MM / 10)))
        assertEquals(listOf(What.DRAWING), drawn(3 * MM / 10).differsIn(drawn(MM / 10)))
        assertEquals(emptyList(), drawn(MM / 10).rescaled(Point.ZERO, 2.0, 2.0).differsIn(drawn(MM / 10)))
        fun custom(radius: Int): Footprint {
            val own = PadShape(PadShape.Kind.CUSTOM, Point(2 * MM, 2 * MM), primitives = listOf(PadPrimitive(rectangle(radius))))
            return footprint(
                pads = listOf(Pad(Uuid.random(), "1", Pad.Kind.SURFACE, Point.ZERO, PadStack(own), LayerSet.of(Layer.FRONT_COPPER))),
            )
        }
        assertEquals(emptyList(), custom(MM / 10).differsIn(custom(MM / 10)))
        assertEquals(listOf(What.PAD_PRIMITIVES), custom(3 * MM / 10).differsIn(custom(MM / 10)))
    }

    @Test
    fun aPadIsTheSameAfterHalfATurnWhereItIsEven() {
        fun of(offset: Int, angle: Double, mode: PadStack.Mode = PadStack.Mode.SAME): Footprint {
            val shape = PadShape(PadShape.Kind.RECTANGLE, Point(2 * MM, MM), Point(offset, 0))
            val stack = PadStack(mapOf(Layer.FRONT_COPPER to shape), mode)
            return footprint(
                pads = listOf(Pad(Uuid.random(), "1", Pad.Kind.PLATED_HOLE, Point.ZERO, stack, LayerSet.copper(2), Angle(angle))),
            )
        }
        assertEquals(emptyList(), of(0, 180.0).differsIn(of(0, 0.0)))
        assertTrue(of(MM / 2, 180.0).differsIn(of(MM / 2, 0.0)).isNotEmpty())
        assertTrue(of(0, 180.0, PadStack.Mode.FRONT_INNER_BACK).differsIn(of(0, 0.0)).isNotEmpty())
    }

    @Test
    fun aClosingCornerIsNoDifference() {
        val id = Uuid.parse("f410c44d-8f16-44fd-a119-76d6c2be81cc")
        val placed = kicadBoard("component_classes").all<Footprint>().single { part -> part.drawings.any { it.id == id } }
        fun BoardShape.opened(): BoardShape {
            val line = (graphic.figure as Figure.Polygon).line
            assertEquals(4, line.size)
            return copy(graphic = graphic.copy(figure = Figure.Polygon(Polyline(List(3) { i -> line[i] }, closed = true))))
        }
        val opened = placed.copy(drawings = placed.drawings.map { if (it is BoardShape && it.id == id) it.opened() else it })
        assertEquals(emptyList(), opened.differsIn(placed, 2))
    }

    @Test
    fun aNanometreIsNoDifference() {
        val box = Box(-1_480_000, -730_000, 1_480_000, 730_000)
        val rectangle = Figure.Rectangle(box.origin, box.end)
        fun side(from: Point, to: Point) = shape(Figure.Segment(from, to), Layer.FRONT_COURTYARD)
        fun lines(off: Int) = listOf(
            side(Point(-900_000, 550_000), Point(-900_000, 1_700_000)),
            side(Point(-900_000 - off, 1_700_000), Point(900_000, 1_700_000)),
        )
        val library = footprint(shapes = lines(0) + shape(rectangle))
        val corners =
            line(box.left - 1 to box.top, box.right to box.top + 1, box.right + 1 to box.bottom, box.left to box.bottom - 1)
        assertEquals(emptyList(), footprint(shapes = lines(1) + shape(Figure.Polygon(corners))).differsIn(library))
    }

    @Test
    fun aCircleOfAPolygonStaysOneAsItsFootprintTurns() {
        val circle = Polyline().also {
            it.add(Arc.about(Point.ZERO, Point(MM, 0), Angle.FULL))
            it.isClosed = true
        }
        val footprint = footprint(shapes = listOf(shape(Figure.Polygon(circle))))
        fun Footprint.arcs() = ((placed.drawings.single() as BoardShape).figure as Figure.Polygon).line.arcs.size
        val turned = footprint.rotated(Point.ZERO, Angle.HALF) as Footprint
        assertEquals(listOf(1, 1), listOf(footprint.arcs(), turned.arcs()))
        assertEquals(1, turned.flipped(Point.ZERO, TurnOver(Flip.LEFT_RIGHT, 2)).arcs())
    }

    @Test
    fun aRoundPadIsTheSameHoweverItIsTurned() {
        fun of(kind: PadShape.Kind, angle: Double): Footprint {
            val stack = PadStack(mapOf(Layer.FRONT_COPPER to PadShape(kind, Point(MM, MM))))
            return footprint(pads = listOf(Pad(Uuid.random(), "1", Pad.Kind.SURFACE, Point.ZERO, stack, LayerSet.copper(2), Angle(angle))))
        }
        assertEquals(emptyList(), of(PadShape.Kind.CIRCLE, 30.0).differsIn(of(PadShape.Kind.CIRCLE, 0.0)))
        assertTrue(of(PadShape.Kind.RECTANGLE, 30.0).differsIn(of(PadShape.Kind.RECTANGLE, 0.0)).isNotEmpty())
    }
}
