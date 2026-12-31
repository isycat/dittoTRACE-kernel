package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardLayers
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.Nets
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.RuleArea
import dittotrace.board.SchematicOrigin
import dittotrace.board.StackLayer
import dittotrace.board.Stackup
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.files.readBoard
import dittotrace.board.find
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.testkit.kicadFile
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MM = 1_000_000

class BoardPiecesTest {
    private val random = Random(1)

    private fun newId() = Uuid.random(random)

    private fun at(x: Int, y: Int) = Point(x * MM, y * MM)

    private fun line(x: Int, y: Int, layer: Layer = Layer.FRONT_SILK) =
        BoardShape(newId(), Graphic(Figure.Segment(at(0, 0), at(x, y)), Stroke(MM / 10)), layer)

    private val a = line(10, 0)
    private val b = line(10, 6)

    private fun parallel(a: BoardItem, b: BoardItem, value: Double? = null) = Constraint(
        newId(),
        Constraint.Kind.PARALLEL,
        listOf(Constraint.Member(a.id, Constraint.Anchor.WHOLE), Constraint.Member(b.id, Constraint.Anchor.WHOLE)),
        value,
    )

    private fun board(vararg items: BoardItem) = Board().edited { items.forEach { add(it) } }

    private fun ids(vararg items: BoardItem) = items.map { it.id }

    private fun Board.pasted(piece: Board, pasting: Pasting = Pasting()) = withPasted(piece, random, pasting)

    @Test
    fun constraintsAreCopiedWithAllTheyAreAbout() {
        val constraint = parallel(a, b, 90.0)
        val board = board(a, b, constraint)
        val pasted = Board().pasted(board.piece(ids(a, b)))
        assertEquals(3, pasted.board.items.size)
        val copy = pasted.board.all<Constraint>().single()
        assertNotEquals(constraint.id, copy.id)
        assertEquals(constraint.copy(id = copy.id, members = copy.members), copy)
        assertEquals(ids(a, b).map(pasted.ids::getValue), copy.members.map { it.id })
        assertTrue(copy.members.all { it.id in pasted.board.handles })
        assertEquals(emptyList(), board.piece(ids(a)).all<Constraint>())
        assertEquals(emptyList(), board.piece(ids(a, constraint)).all<Constraint>())
    }

    @Test
    fun whatTheBoardHasNoLayerForIsLeft() {
        val target = Board(layers = BoardLayers(enabled = LayerSet.copper(2) + Layer.FRONT_SILK))
        val behind = line(1, 1, Layer.BACK_SILK)
        val group = Group(newId(), "", ids(a, behind))
        val alone = Group(newId(), "", ids(behind))
        val footprint = Footprint(newId(), LibraryId("", "R"), Layer.BACK_COPPER, drawings = listOf(line(2, 2, Layer.BACK_SILK)))
        val pasted = target.pasted(board(a, behind, group, alone, parallel(a, behind), footprint))
        assertEquals(setOf(behind.id), pasted.left)
        assertEquals(listOf(pasted.ids.getValue(a.id)), pasted.board.all<Group>().single().members)
        assertEquals(1, pasted.board.all<Footprint>().single().drawings.size)
        assertEquals(emptyList(), pasted.board.all<Constraint>())
        val buried = Via(newId(), at(0, 0), PadStack(PadShape()), Via.Kind.BLIND, last = Layer.inner(1))
        assertEquals(setOf(buried.id), target.pasted(board(buried)).left)
    }

    @Test
    fun whatIsInAFootprintIsCopiedAsOnABoard() {
        val footprint =
            Footprint(newId(), LibraryId("", "R"), Layer.FRONT_COPPER, drawings = listOf(a, b), constraints = listOf(parallel(a, b)))
        val contents = footprint.contents()
        assertEquals(footprint, footprint.withContents(contents))
        assertEquals(1, contents.piece(ids(a, b)).all<Constraint>().size)
        assertEquals(0, contents.piece(ids(a)).all<Constraint>().size)
        val twice = footprint.withContents(contents.pasted(board(footprint)).board)
        assertEquals(4 to 2, twice.drawings.size to twice.constraints.size)
        val whole = footprint.withContents(contents.pasted(footprint.contents()).board)
        assertEquals(4 to 2, whole.drawings.size to whole.constraints.size)
        assertEquals(whole.drawings.drop(2).map { it.id }, whole.constraints[1].members.map { it.id })
    }

    @Test
    fun copiesAreHeldAsTheirOriginalsAre() {
        val c = line(0, 20)
        val board = board(a, b, c, parallel(a, b), parallel(a, c))
        val copied = board.withCopies(ids(a, b), random)
        assertEquals(3, copied.board.all<Constraint>().size)
        assertEquals(ids(a, b).map(copied.ids::getValue), copied.board.all<Constraint>().last().members.map { it.id })
        assertEquals(2, board.withCopies(ids(c), random).board.all<Constraint>().size)
        val footprint =
            Footprint(newId(), LibraryId("", "R"), Layer.FRONT_COPPER, drawings = listOf(a, b), constraints = listOf(parallel(a, b)))
        val copy = board(footprint).withCopies(ids(footprint), random).board.all<Footprint>().last()
        assertEquals(copy.drawings.map { it.id }, copy.constraints.single().members.map { it.id })
        assertTrue(copy.drawings.none { it.id == a.id || it.id == b.id })
    }

    @Test
    fun groupsAreCopiedWithTheirMembers() {
        val generator = Generator(newId(), "tuning_pattern", "", Layer.FRONT_COPPER, emptyMap(), members = ids(a, b))
        val group = Group(newId(), "outer", listOf(generator.id))
        val board = board(a, b, generator, group, parallel(a, b))
        val copied = board.withCopies(ids(group), random)
        val now = copied.board
        assertEquals(board.items.size * 2, now.items.size)
        val (outer, copy) = now.all<Group>()
        assertEquals(group, outer)
        assertEquals("outer" to listOf(copied.ids.getValue(generator.id)), copy.name to copy.members)
        val (inner, other) = now.all<Generator>()
        assertEquals(generator, inner)
        assertEquals(ids(a, b).map(copied.ids::getValue), other.members)
        assertEquals(other.members, now.all<Constraint>().last().members.map { it.id })
    }

    @Test
    fun aCopyJoinsTheGroupOfItsOriginal() {
        val group = Group(newId(), "", ids(a, b))
        val copied = board(a, b, group).withCopies(ids(a), random)
        assertEquals(group.members + copied.ids.getValue(a.id), copied.board.all<Group>().single().members)
        val empty = Group(newId(), "", emptyList())
        assertEquals(1, board(empty).withCopies(ids(empty), random).board.items.size)
    }

    private fun part(reference: String, y: Int = 0) = Footprint(
        newId(),
        LibraryId("", "R"),
        Layer.FRONT_COPPER,
        Transform(at(0, y)),
        fields = listOf(
            FootprintField(
                FootprintField.REFERENCE,
                BoardText(newId(), StyledText(reference, TextFormat(Point(MM, MM))), at(0, 0), Layer.FRONT_SILK),
            ),
        ),
        origin = SchematicOrigin(UuidPath(listOf(newId()))),
    )

    @Test
    fun pastedPartsGetReferencesAsAsked() {
        val target = board(part("R1"), part("R2"), part("R4"))
        val piece = board(part("R1"), part("R2"), part("C7"), part("R1", y = 5))
        fun references(how: PastedReferences) = target.pasted(piece, Pasting(how)).board.all<Footprint>().drop(3).map { it.reference }
        assertEquals(listOf("R1", "R2", "C7", "R1"), references(PastedReferences.KEEP))
        assertEquals(List(4) { "REF**" }, references(PastedReferences.CLEAR))
        assertEquals(listOf("R5", "R6", "C7", "R3"), references(PastedReferences.RENUMBER))
        assertTrue(target.pasted(piece).board.all<Footprint>().drop(3).all { it.origin.path == UuidPath() })
    }

    @Test
    fun netsAreKnownByTheirNames() {
        fun track(net: Int) = TrackSegment(newId(), at(0, 0), at(5, 0), MM, Layer.FRONT_COPPER, net)
        val source = Board(nets = Nets().edited { listOf("unused", "GND", "VCC").forEach(::named) })
        val tracks = listOf("GND", "VCC").map { track(source.nets.find(it)!!) }
        val piece = source.edited { tracks.forEach(::add) }.piece(tracks.map { it.id })
        assertNull(piece.nets.find("unused"))
        val target = Board(nets = Nets().edited { named("VCC") })
        val pasted = target.pasted(piece).board
        assertEquals(listOf("GND", "VCC"), pasted.all<TrackSegment>().map { pasted.nets.name(it.net) })
        assertEquals(target.nets.find("VCC"), pasted.nets.find("VCC"))
        val apart = target.pasted(piece, Pasting(keepsNets = false)).board
        assertTrue(apart.all<TrackSegment>().all { it.net == Nets.NONE })
        assertNull(apart.nets.find("GND"))
    }

    @Test
    fun pastedZonesGetNamesOfTheirOwn() {
        fun zone(name: String) = Zone(newId(), null, LayerSet.of(Layer.FRONT_COPPER), name = name)
        val names = board(zone("A")).pasted(board(zone("A"), zone("A"), zone("B"), zone(""))).board.all<Zone>().map { it.name }
        assertEquals(listOf("A", "A_1", "A_2", "B", ""), names)
        val link = newId()
        val area = RuleArea(repetition = RuleArea.Repetition(link))
        val pasted = Board().pasted(board(zone("C").copy(rule = area), zone("D").copy(rule = area))).board.all<Zone>()
        assertEquals(1, pasted.map { it.rule?.repetition?.link }.toSet().size)
        assertNotEquals(link, pasted[0].rule?.repetition?.link)
    }

    private fun kicadBoard(name: String): Board = readBoard(kicadFile("qa/data/pcbnew/$name.kicad_pcb")).value

    private val appending = Pasting(keepsOrigins = true, addsLayers = true)

    @Test
    fun aBoardGrowsByTheLayersOfAnother() {
        val four = kicadBoard("issue3812")
        val six = kicadBoard("issue18142")
        val grown = four.pasted(six, appending).board
        val copper = listOf(Layer.FRONT_COPPER, Layer.inner(1), Layer.inner(2), Layer.BACK_COPPER)
        assertEquals(listOf("Top_layer", "GND_layer", "VDD_layer", "Bottom_layer"), copper.map(grown.layers::name))
        assertEquals(6, grown.layers.copperCount)
        assertEquals(4 to 6, four.stackup.copper() to grown.stackup.copper())
        assertEquals("ENIG", grown.stackup.finish)
        fun core(board: Board) = board.stackup.layers.first { it.kind == StackLayer.Kind.DIELECTRIC }
        assertEquals(core(four), core(grown))
        assertEquals(four.items.size + six.items.size, grown.items.size)
    }

    private fun Stackup.copper() = layers.count { it.kind == StackLayer.Kind.COPPER }

    @Test
    fun layersTakeThePlaceOfOthers() {
        val source = kicadBoard("issue3812")
        fun tracks(board: Board) = listOf(1, 2).map { inner -> board.all<TrackSegment>().count { it.layer == Layer.inner(inner) } }
        val same = Board().pasted(source, appending).board
        assertEquals(tracks(source), tracks(same))
        assertTrue(tracks(same)[1] > 0)
        val swapped = appending.copy(layers = mapOf(Layer.inner(1) to Layer.inner(2), Layer.inner(2) to Layer.inner(1)))
        assertEquals(tracks(source).reversed(), tracks(Board().pasted(source, swapped).board))
    }

    @Test
    fun layersWithOtherNamesAreMatched() {
        val six = kicadBoard("issue18142").layers
        val four = kicadBoard("issue3812").layers
        assertNull(six.matching(six))
        assertEquals(Layer.inner(1), six.matching(four)?.get(Layer.inner(1)))
        val renamed = four.copy(names = four.names + mapOf(Layer.inner(1) to "VDD_layer", Layer.inner(2) to "GND_layer"))
        assertEquals(Layer.inner(2), four.matching(renamed)?.get(Layer.inner(1)))
    }
}
