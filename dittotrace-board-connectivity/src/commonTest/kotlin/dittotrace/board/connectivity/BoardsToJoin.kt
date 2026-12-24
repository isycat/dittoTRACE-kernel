package dittotrace.board.connectivity

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardLayers
import dittotrace.board.Drill
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TrackSegment
import dittotrace.board.UnusedRings
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneFill
import dittotrace.board.files.readBoard
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.testkit.kicadFile

internal const val MM = 1_000_000
internal const val NET = 1

internal fun kicadBoard(name: String): Board = readBoard(kicadFile("qa/data/pcbnew/$name.kicad_pcb")).value

/** A board with [items] under the handles 0, 1 and on, on four copper layers and with the nets GND and VCC. */
internal fun boardOf(vararg items: BoardItem): Board = Board(
    nets = Nets().edited {
        named("GND")
        named("VCC")
    },
    layers = BoardLayers(LayerSet.copper(4)),
).edited { items.forEach { add(it) } }

internal fun mm(x: Double, y: Double = 0.0) = Point((x * MM).toInt(), (y * MM).toInt())

internal fun track(from: Point, to: Point, layer: Layer = Layer.FRONT_COPPER, net: Int = NET) =
    TrackSegment(Uuid.random(), from, to, MM / 4, layer, net)

internal fun via(at: Point, net: Int = NET, rings: UnusedRings = UnusedRings.KEEP) =
    Via(Uuid.random(), at, PadStack(round(0.6), round(0.3).drill()).copy(unusedRings = rings), net = net)

internal fun round(size: Double) = PadShape(size = mm(size, size))

internal fun PadShape.drill() = Drill(size)

internal fun pad(at: Point, net: Int = NET, stack: PadStack = PadStack(round(1.0))) = Pad(
    Uuid.random(),
    "1",
    if (stack.drill == null) Pad.Kind.SURFACE else Pad.Kind.PLATED_HOLE,
    at,
    stack,
    if (stack.drill == null) LayerSet.of(Layer.FRONT_COPPER) else LayerSet.ALL_COPPER,
    net = net,
)

internal fun footprint(vararg pads: Pad, at: Point = Point.ZERO) =
    Footprint(Uuid.random(), LibraryId("", "Part"), Layer.FRONT_COPPER, Transform(at), pads = pads.toList())

/** A zone on the front that is filled with rectangles, each given by two corners. */
internal fun zone(net: Int, vararg islands: Pair<Point, Point>): Zone {
    val fill = PolygonSet(
        islands.mapTo(ArrayList()) { (a, b) ->
            Polygon(mutableListOf(Polyline(listOf(a, Point(b.x, a.y), b, Point(a.x, b.y)), closed = true)))
        },
    )
    return Zone(
        Uuid.random(),
        fill.polygons[0],
        LayerSet.of(Layer.FRONT_COPPER),
        net,
        isFilled = true,
        fills = mapOf(Layer.FRONT_COPPER to ZoneFill(fill)),
    )
}

internal fun padKey(handle: Int, index: Int = 0) = ItemKey(handle, ItemKey.Part.PAD, index)
