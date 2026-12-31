package dittotrace.board.generators

import dittotrace.board.Board
import dittotrace.board.Drill
import dittotrace.board.Generator
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TrackSegment
import dittotrace.board.TurnOver
import dittotrace.board.Via
import dittotrace.board.find
import dittotrace.board.flipped
import dittotrace.board.moved
import dittotrace.board.renewed
import dittotrace.board.rotated
import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.otherEnd
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ViaStackTest {
    private val random = Random(3)
    private val at = SMALL.at
    private val aside = mm(10.35, 10.0)
    private val staggered = SMALL.copy(isStaggered = true, pitch = mm(0.35), places = listOf(at, aside))

    private val Board.stack: ViaStack get() = assertNotNull(ViaStack.of(generator))
    private val Board.made: List<Via> get() = viasOf(generator)
    private val Board.links: List<TrackSegment> get() = membersOf(generator).filterIsInstance<TrackSegment>()

    private fun micro(p: Point, first: Layer, last: Layer, net: Int = 0, size: Double = 0.3, kind: Via.Kind = Via.Kind.MICRO) = Via(
        Uuid.random(random),
        p,
        PadStack(PadShape(size = mm(size, size)), Drill(mm(0.15, 0.15), first = first, last = last)),
        kind,
        first,
        last,
        net,
    )

    private fun Board.plus(vararg vias: Via): Board = edited { vias.forEach(::add) }

    private fun found(vararg vias: Via, copper: Int = 4): ViaStack.Found =
        ViaStack.of(vias.toList(), bookOf(copper = copper).facts.board.plus(*vias))

    @Test
    fun aStackIsReadAsItWasWritten() {
        val stack = staggered.copy(places = listOf(at, aside, mm(10.7, 10.0)), isCapped = true, hasClassSize = true, preset = "HDI stack")
        val again = reread(bookOf().stacked(stack))
        assertEquals(stack, again.stack)
        assertEquals(3, again.generator.members.size)
    }

    @Test
    fun aStackHasAViaFromEachLayerToTheNext() {
        val board = bookOf().stacked(SMALL)
        val pairs = board.made.map { it.first to it.last }
        assertEquals(listOf(Layer.FRONT_COPPER to Layer.IN_1, Layer.IN_1 to Layer.IN_2), pairs)
        assertTrue(board.made.all { it.kind == Via.Kind.MICRO && it.at == at })
        assertEquals(emptyList(), board.links)
    }

    @Test
    fun tracksJoinViasThatAreAside() {
        val board = bookOf().stacked(staggered)
        assertEquals(listOf(at, aside), board.made.map { it.at })
        val link = board.links.single()
        assertEquals(Triple(Layer.IN_1, at, aside), Triple(link.layer, link.start, link.end))
        val longer = bookOf(copper = 6).stacked(staggered.copy(last = Layer.inner(3), places = listOf(at, aside, mm(10.7, 10.0))))
        assertEquals(3 to 2, longer.made.size to longer.links.size)
        assertEquals(1, board.made.count { Layer.IN_2 in it.layers })
        assertEquals(aside, board.made.single { Layer.IN_2 in it.layers }.at)
    }

    @Test
    fun aMovedStackMovesItsVias() {
        val book = bookOf()
        val board = book.stacked(staggered)
        fun made(change: (Generator) -> Generator): Set<Point> {
            val generator = change(board.generator)
            return book.after(board).regenerated(generator, random).made.map { it.at }.toSet()
        }
        val way = mm(5.0, -3.0)
        assertEquals(setOf(at + way, aside + way), made { it.moved(way) as Generator })
        assertEquals(setOf(at, at - (aside - at)), made { it.rotated(at, Angle.HALF) as Generator })
    }

    @Test
    fun partsKeepTheirIdsAsTheStackMoves() {
        var book = bookOf(copper = 6)
        book = book.after(book.stacked(SMALL.copy(last = Layer.inner(4), isStaggered = true, pitch = mm(0.5))))
        val before = book.facts.board.generator.members.toSet()
        val count = book.facts.board.all<Via>().size
        repeat(5) {
            val moved = book.facts.board.generator.moved(mm(0.2, 0.0)) as Generator
            book = book.after(book.regenerated(moved, random))
        }
        assertEquals(before, book.facts.board.generator.members.toSet())
        assertEquals(count, book.facts.board.all<Via>().size)
        assertEquals(mm(11.0, 10.0), book.facts.board.made.first().at)
    }

    @Test
    fun aStackTurnedOverIsOnTheOtherSide() {
        val turn = TurnOver(Flip.LEFT_RIGHT, 4)
        val generator = bookOf().stacked(staggered).generator
        val over = generator.flipped(Point.ZERO, turn) as Generator
        val stack = assertNotNull(ViaStack.of(over))
        assertEquals(Layer.BACK_COPPER to Layer.IN_1, stack.first to stack.last)
        assertEquals(listOf(at, aside).map { Point(-it.x, it.y) }, stack.places)
        val back = assertNotNull(ViaStack.of(over.flipped(Point.ZERO, turn) as Generator))
        assertEquals(Layer.FRONT_COPPER to Layer.IN_2, back.first to back.last)
    }

    @Test
    fun aStackThatTheBoardHasNoLayersForMakesNothing() {
        val book = bookOf()
        val board = book.facts.board
        assertEquals(emptyList(), book.stacked(SMALL.copy(last = Layer.inner(6))).generator.members)
        fun isSpan(first: Layer, last: Layer) = SMALL.copy(first = first, last = last).layers(board).isNotEmpty()
        assertFalse(isSpan(Layer.FRONT_COPPER, Layer.inner(6)))
        assertFalse(isSpan(Layer.FRONT_COPPER, Layer.FRONT_COPPER))
        assertFalse(isSpan(Layer.FRONT_COPPER, Layer.UNDEFINED))
        assertFalse(isSpan(Layer.UNDEFINED, Layer.IN_2))
        assertTrue(isSpan(Layer.FRONT_COPPER, Layer.IN_2))
        assertTrue(isSpan(Layer.FRONT_COPPER, Layer.BACK_COPPER))
    }

    @Test
    fun viasStayWhereAStackCannotBeMade() {
        val book = bookOf()
        val board = book.stacked(SMALL)
        val now = book.after(board).withViaStack(SMALL.copy(last = Layer.inner(6)), board.generator, random = random)
        assertEquals(board.made, now.made)
    }

    @Test
    fun viasOnOneAnotherAreAStack() {
        val stack = assertIs<ViaStack.Found.Stack>(
            found(micro(at, Layer.FRONT_COPPER, Layer.IN_1), micro(at, Layer.IN_1, Layer.IN_2)),
        ).stack
        assertFalse(stack.isStaggered)
        assertEquals(Triple(Layer.FRONT_COPPER, Layer.IN_2, mm(0.3)), Triple(stack.first, stack.last, stack.diameter))
        assertEquals(ViaStack.Found.NoStack, found(micro(at, Layer.FRONT_COPPER, Layer.IN_1), micro(at, Layer.IN_2, Layer.BACK_COPPER)))
    }

    @Test
    fun aStackIsFoundWithTheCapsOfItsEnds() {
        fun Via.capped() = copy(stack = stack.copy(isCapped = true))
        val front = found(micro(at, Layer.FRONT_COPPER, Layer.IN_1).capped(), micro(at, Layer.IN_1, Layer.IN_2))
        assertTrue(assertIs<ViaStack.Found.Stack>(front).stack.isCapped)
        val back = found(micro(at, Layer.IN_1, Layer.IN_2), micro(at, Layer.IN_2, Layer.BACK_COPPER).capped())
        assertTrue(assertIs<ViaStack.Found.Stack>(back).stack.isCapped)
    }

    @Test
    fun viasOnOneAnotherInAStaggeredStackKeepTheirPlaces() {
        val vias = arrayOf(
            micro(at, Layer.FRONT_COPPER, Layer.IN_1),
            micro(at, Layer.IN_1, Layer.IN_2),
            micro(aside, Layer.IN_2, Layer.inner(3)),
        )
        val stack = assertIs<ViaStack.Found.Stack>(found(*vias, copper = 6)).stack
        assertTrue(stack.isStaggered)
        assertEquals(listOf(at, at, aside), stack.places)
    }

    @Test
    fun onlyTracksFromViaToViaBelongToAStack() {
        val board = bookOf(copper = 4).facts.board
        val next = at + mm(0.35, 0.0)
        val vias = listOf(micro(at, Layer.FRONT_COPPER, Layer.IN_1, 1), micro(next, Layer.IN_1, Layer.IN_2, 1))
        val stack = assertIs<ViaStack.Found.Stack>(ViaStack.of(vias, board)).stack
        fun track(to: Point, layer: Layer = Layer.IN_1, net: Int = 1) = TrackSegment(Uuid.random(random), at, to, mm(0.1), layer, net)
        val link = track(next)
        val others = listOf(track(next, Layer.IN_2), track(next, net = 2), track(at + mm(4.0, 0.0)), track(at))
        assertEquals(listOf(link), stack.links(others + link, 1, board))
    }

    @Test
    fun viasThatDifferAreNoStack() {
        val top = micro(at, Layer.FRONT_COPPER, Layer.IN_1, net = 1)
        assertEquals(ViaStack.Found.NoStack, found(top, micro(at, Layer.IN_1, Layer.IN_2, net = 2)))
        assertIs<ViaStack.Found.Stack>(found(top, micro(at, Layer.IN_1, Layer.IN_2, net = 1)))
        assertEquals(ViaStack.Found.SizesDiffer, found(top, micro(at, Layer.IN_1, Layer.IN_2, net = 1, size = 0.25)))
        for (kind in listOf(Via.Kind.BLIND, Via.Kind.BURIED, Via.Kind.THROUGH)) {
            assertEquals(ViaStack.Found.NoStack, found(top, micro(at, Layer.IN_1, Layer.IN_2, net = 1, kind = kind)))
        }
        val board = bookOf().stacked(SMALL)
        assertEquals(ViaStack.Found.NoStack, ViaStack.of(board.made, board))
    }

    @Test
    fun aFoundStackIsFilledAsTheBoardSays() {
        for (isFilled in listOf(false, true)) {
            val book = bookOf(setup = if (isFilled) "(filling yes)" else "(filling no)")
            val vias = listOf(micro(at, Layer.FRONT_COPPER, Layer.IN_1), micro(aside, Layer.IN_1, Layer.IN_2))
            val stack = assertIs<ViaStack.Found.Stack>(ViaStack.of(vias, book.facts.board)).stack
            assertEquals(isFilled, stack.isFilled)
        }
    }

    @Test
    fun layersThatDoNotExistAreNotTaken() {
        val generator = SMALL.addTo(newStack())
        val wrong = mapOf("start_layer" to "Not.A.Layer", "end_layer" to "B.Adhes").mapValues { Generator.Text(it.value) }
        val stack = assertNotNull(ViaStack.of(generator.copy(layer = Layer.IN_1, values = generator.values + wrong)))
        assertEquals(Layer.IN_1, stack.first)
        assertTrue(stack.last.isCopper)
    }

    @Test
    fun aStackIsBegunOnlyFromItsEnds() {
        fun end(first: Layer, last: Layer, from: Layer) = ViaStack.otherEnd(first, last, from)
        val front = Layer.FRONT_COPPER
        assertEquals(Layer.IN_2, end(front, Layer.IN_2, front))
        assertEquals(front, end(front, Layer.IN_2, Layer.IN_2))
        assertEquals(Layer.inner(3), end(Layer.BACK_COPPER, Layer.inner(3), Layer.BACK_COPPER))
        assertNull(end(front, Layer.IN_2, Layer.IN_1))
        assertNull(end(front, Layer.IN_2, Layer.inner(4)))
        assertNull(end(front, front, front))
    }

    @Test
    fun aViaThroughManyLayersBecomesAStack() {
        val book = bookOf("""(net 1 "N1")""")
        val via = micro(at, Layer.FRONT_COPPER, Layer.IN_2, net = 1)
        val whole = book.facts.board.plus(via)
        assertEquals(listOf(via), whole.viasForStacks())
        val board = book.after(whole).withStacksFor(listOf(via), SMALL, random)
        assertEquals(2, board.made.size)
        assertTrue(board.made.all { it.at == at && it.net == 1 })
        assertEquals(board.made.toSet(), board.all<Via>().toSet())
        assertEquals(emptyList(), board.viasForStacks())
        assertEquals(listOf(via), whole.all<Via>())
    }

    @Test
    fun onlyLooseMicroviasThroughManyLayersCanBeStacks() {
        val loose = micro(at, Layer.FRONT_COPPER, Layer.IN_2)
        val owned = micro(mm(40.0, 10.0), Layer.FRONT_COPPER, Layer.IN_2)
        val board = bookOf(copper = 6).facts.board.plus(
            loose,
            micro(mm(20.0, 10.0), Layer.FRONT_COPPER, Layer.IN_1),
            micro(mm(30.0, 10.0), Layer.FRONT_COPPER, Layer.IN_2, kind = Via.Kind.BURIED),
            micro(mm(35.0, 10.0), Layer.FRONT_COPPER, Layer.BACK_COPPER, kind = Via.Kind.THROUGH),
            owned,
        ).edited { add(newStack().copy(members = listOf(owned.id))) }
        assertEquals(listOf(loose), board.viasForStacks())
    }

    @Test
    fun otherViasStayAsOneBecomesAStack() {
        val book = bookOf(copper = 6)
        val vias = listOf(mm(50.0, 50.0), at).map { micro(it, Layer.FRONT_COPPER, Layer.IN_2) }
        val rules = book.after(book.facts.board.plus(*vias.toTypedArray()))
        val board = rules.withStacksFor(vias.drop(1), SMALL, random)
        assertEquals(at, board.stack.at)
        assertEquals(vias.take(1), board.viasForStacks())
        assertEquals(2, rules.withStacksFor(vias, SMALL, random).all<Generator>().size)
    }

    @Test
    fun aStackInThePlaceOfAViaCanHaveTheSizeOfItsNetClass() {
        val project = """{"net_settings": {"classes": [{"name": "Default", "microvia_diameter": 0.25, "microvia_drill": 0.12}]}}"""
        val book = bookOf(project = project)
        val via = micro(at, Layer.FRONT_COPPER, Layer.IN_2, size = 0.4)
        val board = book.after(book.facts.board.plus(via)).withStacksFor(listOf(via), SMALL.copy(hasClassSize = true), random)
        assertTrue(board.stack.hasClassSize)
        assertEquals(setOf(mm(0.25) to mm(0.12)), board.made.map { it.width(it.first) to it.drill }.toSet())
    }

    @Test
    fun theNetIsThatOfTheCopperUnderTheStack() {
        val pad = """(pad "1" smd circle (at 0 0) (size 1 1) (layers "F.Cu") (net "A"))"""
        val hole = """(pad "" np_thru_hole circle (at 0 0) (size 2 2) (drill 1) (layers "*.Cu"))"""
        val book = bookOf(
            """
            (footprint "a" (layer "F.Cu") (at 5 5) $pad) (footprint "b" (layer "F.Cu") (at 30 30) $hole)
            (segment (start 19 20) (end 21 20) (width 0.3) (layer "F.Cu") (net "B"))
            (segment (start 29 30) (end 31 30) (width 0.3) (layer "F.Cu") (net "B"))
            (segment (start 9 10) (end 11 10) (width 0.3) (layer "In1.Cu") (net "A"))
            """,
        )
        val view = book.facts.view
        val nets = book.facts.board.nets
        val front = LayerSet.of(Layer.FRONT_COPPER)
        fun netAt(x: Double, layers: LayerSet = front) = nets.name(view.netAt(mm(x, x), layers))
        assertEquals(listOf("A", "B", "B", "", ""), listOf(5.0, 20.0, 30.0, 40.0, 10.0).map { netAt(it) })
        assertEquals("A", netAt(10.0, LayerSet.of(listOf(Layer.FRONT_COPPER, Layer.IN_1, Layer.IN_2))))
        val a = assertNotNull(nets.find("A"))
        val board = book.stacked(SMALL, a)
        assertEquals(setOf(a), board.made.map { it.net }.toSet())
        val b = assertNotNull(nets.find("B"))
        assertEquals(setOf(b), book.after(board).withViaStack(SMALL, board.generator, b, random).made.map { it.net }.toSet())
        val again = reread(board)
        assertEquals(setOf("A"), again.made.map { again.nets.name(it.net) }.toSet())
    }

    @Test
    fun aStackWithoutViasIsNotWritten() {
        val board = bookOf().facts.board.edited { add(SMALL.addTo(newStack())) }
        assertEquals(1, board.all<Generator>().size)
        assertEquals(0, reread(board).all<Generator>().size)
    }

    @Test
    fun aRemovedStackTakesItsViasWithIt() {
        val board = bookOf().stacked(staggered)
        val bare = board.without(board.generator)
        assertEquals(0, bare.all<Generator>().size + bare.all<Via>().size + bare.all<TrackSegment>().size)
        assertEquals(2, board.all<Via>().size)
    }

    @Test
    fun aLongerStackHasMoreVias() {
        val book = bookOf(copper = 6)
        val board = book.stacked(SMALL.copy(last = Layer.IN_1))
        assertEquals(1, board.made.size)
        val now = book.after(board).withViaStack(SMALL.copy(last = Layer.inner(4)), board.generator, random = random)
        assertEquals(4, now.made.size)
        assertEquals(4, now.all<Via>().size)
        assertTrue(now.made.any { it.first == Layer.inner(3) && it.last == Layer.inner(4) })
    }

    @Test
    fun aLongerStaggeredStackGoesOnAsItWent() {
        val pitch = mm(0.0, 0.5)
        val stack = staggered.copy(last = Layer.inner(3), pitch = mm(0.5), places = listOf(at, at + pitch))
        assertEquals(listOf(at, at + pitch, at + pitch * 2), bookOf(copper = 6).stacked(stack).made.map { it.at })
    }

    @Test
    fun onlyViasOnTheOutsideAreCapped() {
        val book = bookOf(copper = 6)
        val outer = book.stacked(SMALL.copy(last = Layer.inner(3), isCapped = true)).made
        assertTrue(outer.all { it.stack.isFilled == true })
        assertEquals(listOf(Layer.FRONT_COPPER), outer.filter { it.stack.isCapped == true }.map { it.first })
        val inner = book.stacked(SMALL.copy(first = Layer.IN_1, last = Layer.inner(3), isCapped = true)).made
        assertEquals(2, inner.size)
        assertTrue(inner.none { it.stack.isCapped == true })
    }

    @Test
    fun aGeneratorIsOnTheFirstLayerOfItsStack() {
        val generator = SMALL.copy(first = Layer.IN_1, last = Layer.inner(3)).addTo(newStack())
        assertEquals(Layer.IN_1, generator.layer)
        assertEquals(Layer.IN_1, ViaStack.of(generator)?.first)
    }

    @Test
    fun aCopyOfAStackHasItsOwnVias() {
        val board = bookOf().stacked(SMALL)
        val ids = HashMap<Uuid, Uuid>()
        val copies = (board.membersOf(board.generator) + board.generator).map { item ->
            item.renewed { ids.getOrPut(it) { Uuid.random(random) } }
        }
        val copy = copies.last() as Generator
        assertNotEquals(board.generator.id, copy.id)
        assertEquals(copies.dropLast(1).map { it.id }, copy.members)
        assertEquals(2, board.edited { copies.forEach(::add) }.viasOf(copy).size)
    }

    @Test
    fun aBoardOfKicadHasItsStacks() {
        val board = kicadBoard("via_stacks").board
        val (plain, aside) = board.all<Generator>().partition { ViaStack.of(it)?.isStaggered == false }.let {
            it.first.single() to
                it.second.single()
        }
        val stack = SMALL.copy(at = mm(20.0, 20.0), diameter = mm(0.25), drill = mm(0.1), isCapped = true, preset = "HDI 1+N+1")
        assertEquals(stack, ViaStack.of(plain)?.copy(pitch = 0, places = emptyList()))
        assertEquals(Layer.FRONT_COPPER, plain.layer)
        for (via in board.viasOf(plain)) assertEquals(via.first.isOuterCopper || via.last.isOuterCopper, via.stack.isCapped == true)
        assertEquals(2, plain.members.size)
        val other = assertNotNull(ViaStack.of(aside))
        assertEquals(listOf(Layer.IN_1, Layer.inner(3), Layer.IN_1), listOf(other.first, other.last, aside.layer))
        assertEquals("Staggered 0.45" to mm(0.45), other.preset to other.pitch)
        assertFalse(other.isFilled)
        assertEquals(mm(40.45, 20.0), other.places.last())
        assertEquals(2, other.places.size)
    }

    @Test
    fun tracksOfAStackAreAsWideAsTheRulesAsk() {
        val opened = kicadBoard("via_stack_track_width")
        val stack = SMALL.copy(at = mm(155.0, 209.0), isStaggered = true, pitch = mm(0.6))
        fun width(net: String): Int {
            val board = opened.rules.withViaStack(stack, newStack(), assertNotNull(opened.board.nets.find(net)), random)
            return board.membersOf(board.all<Generator>().last()).filterIsInstance<TrackSegment>().single().width
        }
        assertEquals(mm(0.1), width("/DDR4-PS.CK_P"))
        assertEquals(maxOf(mm(0.08), opened.rules.settings.least.trackWidth), width("/DDR4-PS.RSTN"))
    }

    @Test
    fun viasOfAStackAreAsLargeAsTheRulesAsk() {
        val opened = kicadBoard("via_stack_uvia_rule")
        val net = opened.board.nets.find("P1V8")
        fun sizeAt(x: Double): Pair<Int, Int> {
            val stack = SMALL.copy(at = mm(x, 214.280635), last = Layer.IN_1, hasClassSize = true)
            val board = opened.rules.withViaStack(stack, newStack(), net, random)
            return board.viasOf(board.all<Generator>().last()).single().let { it.width(it.first) to it.drill }
        }
        assertEquals(mm(0.4) to mm(0.2), sizeAt(155.12157))
        assertEquals(mm(0.3) to mm(0.1), sizeAt(175.0))
    }
}
