package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardLayers
import dittotrace.board.BoardText
import dittotrace.board.Drill
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.ItemKey
import dittotrace.board.NetItem
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.PartUnit
import dittotrace.board.PlacedPad
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.find
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MM = 1_000_000

class SwappingTest {
    private val random = Random(1)

    private fun newId() = Uuid.random(random)

    private fun at(x: Double, y: Double) = Point((x * MM).toInt(), (y * MM).toInt())

    private fun pad(number: String, at: Point, offset: Point = Point.ZERO, angle: Double = 0.0, net: Int = 0) = Pad(
        newId(),
        number,
        Pad.Kind.PLATED_HOLE,
        at,
        PadStack(PadShape(size = at(2.0, 2.0), offset = offset), Drill(at(0.8, 0.8))),
        LayerSet.copper(2),
        angle = Angle(angle),
        net = net,
    )

    private fun footprint(vararg pads: Pad, layer: Layer = Layer.FRONT_COPPER, transform: Transform = Transform()) =
        Footprint(newId(), LibraryId("", ""), layer, transform, pads = pads.toList())

    private fun board(vararg items: BoardItem): Board {
        val nets = Board().nets.edited { for (name in listOf("a", "b", "c", "d")) named(name) }
        return Board(nets = nets, layers = BoardLayers(LayerSet.copper(2) + Layer.FRONT_SILK)).edited { items.forEach(::add) }
    }

    private fun padKey(index: Int, footprint: Int = 0) = ItemKey(footprint, ItemKey.Part.PAD, index)

    private fun Board.pads(footprint: Int = 0) = (items[footprint] as Footprint).let { f -> f.pads.map { PlacedPad(it, f.transform) } }

    private fun middles(board: Board) = board.pads().map { it.center(Layer.FRONT_COPPER) }

    private fun assertSwapped(first: Pad, second: Pad) {
        val before = board(footprint(first, second, transform = Transform(at(10.0, 10.0), Angle(90.0))))
        val after = before.withSwapped(listOf(padKey(0), padKey(1)))
        assertEquals(middles(before).reversed(), middles(after))
        assertEquals(before.pads().map { it.pad.stack to it.pad.angle }, after.pads().map { it.pad.stack to it.pad.angle })
        assertEquals(before.pads().map { it.pad }, after.withSwapped(listOf(padKey(0), padKey(1))).pads().map { it.pad })
    }

    @Test
    fun padsWithTheirCopperOnTheHoleSwap() = assertSwapped(pad("1", at(-1.5, 0.0)), pad("2", at(0.0, 0.0)))

    @Test
    fun theCopperOfPadsSwapsAndNotTheHole() {
        assertSwapped(pad("1", at(-1.5, 0.6), at(0.6, 0.0), 90.0), pad("2", at(0.0, 0.0)))
        assertSwapped(pad("1", at(-2.0, 0.5), at(0.3, 0.1), 0.0), pad("2", at(2.0, -0.5), at(-0.2, 0.4), 90.0))
    }

    @Test
    fun aLayerChoosesTheCopperOfPadsWithMany() {
        val shapes = mapOf(
            Layer.FRONT_COPPER to PadShape(size = at(2.0, 2.0)),
            Layer.BACK_COPPER to PadShape(size = at(2.0, 2.0), offset = at(0.0, 1.0)),
        )
        val first = pad("1", at(0.0, 0.0)).copy(stack = PadStack(shapes, PadStack.Mode.PER_LAYER, Drill(at(0.8, 0.8))))
        val before = board(footprint(first, pad("2", at(5.0, 0.0))))
        val keys = listOf(padKey(0), padKey(1))
        assertEquals(listOf(at(5.0, 0.0), at(0.0, 0.0)), before.withSwapped(keys).pads().map { it.at })
        assertEquals(listOf(at(5.0, -1.0), at(0.0, 1.0)), before.withSwapped(keys, Layer.BACK_COPPER).pads().map { it.at })
    }

    @Test
    fun threeItemsGoRound() {
        val tracks = listOf(0.0, 10.0, 20.0).map { TrackSegment(newId(), at(it, 0.0), at(it, 5.0), MM, Layer.FRONT_COPPER) }
        val after = board(tracks[0], tracks[1].copy(layer = Layer.BACK_COPPER), tracks[2]).withSwapped(listOf(0, 1, 2).map(::ItemKey))
        assertEquals(listOf(at(10.0, 0.0), at(20.0, 0.0), at(0.0, 0.0)), after.all<TrackSegment>().map { it.start }.toList())
        assertEquals(
            listOf(Layer.BACK_COPPER, Layer.FRONT_COPPER, Layer.FRONT_COPPER),
            after.all<TrackSegment>().map { it.layer }.toList(),
        )
    }

    @Test
    fun footprintsTakeSideAndAngleOfEachOther() {
        val one = footprint(pad("1", at(1.0, 0.0)), transform = Transform(at(10.0, 0.0), Angle(90.0)))
        val other = footprint(pad("1", at(1.0, 0.0)), layer = Layer.BACK_COPPER, transform = Transform(at(50.0, 0.0), Angle(180.0)))
        val before = board(one, other)
        val after = before.withSwapped(listOf(ItemKey(0), ItemKey(1)))
        fun Board.places() = all<Footprint>().map { Triple(it.at, it.isOnBack, it.transform.rotation) }.toList()
        assertEquals(before.places().reversed(), after.places())
    }

    @Test
    fun aTextOfAFootprintGoesWhereAnotherIs() {
        val text = BoardText(newId(), StyledText("R1", TextFormat(Point(MM, MM))), at(1.0, 0.0), Layer.FRONT_SILK)
        val first = footprint(transform = Transform(at(10.0, 0.0), Angle(90.0))).copy(fields = listOf(FootprintField("Reference", text)))
        val free = BoardText(newId(), StyledText("x", TextFormat(Point(MM, MM))), at(30.0, 5.0), Layer.FRONT_SILK)
        val key = ItemKey(0, ItemKey.Part.FIELD, 0)
        val after = board(first, free).withSwapped(listOf(key, ItemKey(1)))
        assertEquals(at(30.0, 5.0), (after.items[0] as Footprint).let { it.transform.apply(it.fields[0].text.at) })
        assertEquals(first.transform.apply(text.at), (after.items[1] as BoardText).at)
    }

    private fun track(from: Point, to: Point, net: Int, isLocked: Boolean = false) =
        TrackSegment(newId(), from, to, MM / 5, Layer.FRONT_COPPER, net, isLocked = isLocked)

    private fun Board.net(key: ItemKey) = (items.find(key) as NetItem).net

    @Test
    fun copperFollowsThePadsThatSwapNets() {
        val part = footprint(pad("1", at(0.0, 0.0), net = 1), pad("2", at(5.0, 0.0), net = 2))
        val far = footprint(pad("1", at(0.0, 20.0), net = 1))
        val board = board(part, far, track(at(0.0, 0.0), at(0.0, 10.0), 1), track(at(0.0, 10.0), at(0.0, 20.0), 1))
        val swap = assertIs<NetSwap.Done>(Connectivity.of(board).withPadNetsSwapped(listOf(padKey(0), padKey(1))))
        val all = listOf(padKey(0), padKey(1), padKey(0, 1), ItemKey(2), ItemKey(3))
        assertEquals(listOf(padKey(0, 1)), swap.others)
        assertEquals(listOf(2, 1, 1, 2, 2), all.map { swap.board.net(it) })
        val whole = assertIs<NetSwap.Done>(Connectivity.of(board).withPadNetsSwapped(listOf(padKey(0), padKey(1)), withOthers = true))
        assertEquals(listOf(2, 1, 2, 2, 2), all.map { whole.board.net(it) })
    }

    @Test
    fun padsThatAreJoinedOrLockedKeepTheirNets() {
        val part = footprint(pad("1", at(0.0, 0.0), net = 1), pad("2", at(5.0, 0.0), net = 1), pad("3", at(10.0, 0.0), net = 2))
        val joined = Connectivity.of(board(part, track(at(0.0, 0.0), at(5.0, 0.0), 1)))
        assertEquals(NetSwap.Conflict, joined.withPadNetsSwapped(listOf(padKey(0), padKey(1), padKey(2))))
        val locked = Connectivity.of(board(part, track(at(0.0, 0.0), at(0.0, 5.0), 1, isLocked = true)))
        val pads = listOf(padKey(0), padKey(2))
        assertEquals(NetSwap.Locked(listOf(ItemKey(1))), locked.withPadNetsSwapped(pads))
        assertIs<NetSwap.Done>(locked.withPadNetsSwapped(pads, overridesLocks = true))
    }

    @Test
    fun gatesSwapPinByPin() {
        val pads = (1..4).map { pad("$it", at(5.0 * it, 0.0), net = it) }.toTypedArray()
        val connectivity = Connectivity.of(board(footprint(*pads)))
        val first = PartUnit("A", listOf("1", "2"))
        val swap = assertIs<NetSwap.Done>(connectivity.withGateNetsSwapped(0, listOf(first, PartUnit("B", listOf("3", "4")))))
        assertEquals(listOf(3, 4, 1, 2), swap.board.pads().map { it.pad.net })
        assertNull(connectivity.withGateNetsSwapped(0, listOf(first, PartUnit("B", listOf("3")))))
        assertNull(connectivity.withGateNetsSwapped(0, listOf(first, PartUnit("B", listOf("3", "9")))))
    }

    @Test
    fun cornersOfTracksAreRounded() {
        val board =
            board(track(at(0.0, 0.0), at(10.0, 0.0), 1), track(at(10.0, 0.0), at(10.0, 10.0), 1), track(at(10.0, 10.0), at(10.5, 10.0), 1))
        val rounded = Connectivity.of(board).withRoundedTracks(listOf(0, 1, 2), 2 * MM)
        assertEquals(1 to 1, rounded.done to rounded.failed)
        val arc = rounded.board.all<TrackArc>().single()
        assertEquals(setOf(at(8.0, 0.0), at(10.0, 2.0)), setOf(arc.start, arc.end))
        assertEquals(1, arc.net)
        assertEquals(at(8.0, 0.0), (rounded.board.items[0] as TrackSegment).end)
        val crowded = board.edited { add(track(at(10.0, 0.0), at(20.0, 0.0), 1)) }
        assertTrue(Connectivity.of(crowded).withRoundedTracks(listOf(0, 1), MM).let { it.done == 0 && it.failed == 1 })
    }
}
