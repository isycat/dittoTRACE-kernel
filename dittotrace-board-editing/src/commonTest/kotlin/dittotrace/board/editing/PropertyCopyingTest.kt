package dittotrace.board.editing

import dittotrace.board.AlignmentTarget
import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardTableCell
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Drill
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.Group
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.RuleArea
import dittotrace.board.TableBody
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneStyle
import dittotrace.board.find
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Margins
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PropertyCopyingTest {
    private var count = 1L

    private fun nextId() = Uuid(1, count++)

    private fun track(width: Int = 200_000, layer: Layer = Layer.FRONT_COPPER, start: Point = Point.ZERO, net: Int = 0) =
        TrackSegment(nextId(), start, Point(5, 5), width, layer, net)

    private fun shape(width: Int = 200_000) =
        BoardShape(nextId(), Graphic(Figure.Segment(Point.ZERO, Point(5, 5)), Stroke(width)), Layer.FRONT_SILK)

    private fun text(format: TextFormat = TextFormat(Point(100_000, 100_000))) =
        BoardText(nextId(), StyledText("A", format), Point.ZERO, Layer.FRONT_SILK)

    private fun zone(mode: ZoneStyle.Mode, hatchWidth: Int) = Zone(
        nextId(),
        null,
        LayerSet.of(Layer.FRONT_COPPER),
        style = ZoneStyle(mode = mode, hatch = ZoneStyle.Hatch(width = hatchWidth)),
        isFilled = true,
    )

    private fun via(width: Int, drill: Int) =
        Via(nextId(), Point.ZERO, PadStack(PadShape(size = Point(width, width)), Drill(Point(drill, drill))))

    private fun cell(thickness: Int): BoardTableCell {
        val content = StyledText("A", TextFormat(Point(100_000, 100_000), thickness = thickness))
        return BoardTableCell(
            BoardTextBox(nextId(), content, Figure.Rectangle(Point.ZERO, Point(9, 9)), Margins(0, 0, 0, 0), Layer.FRONT_SILK),
        )
    }

    private fun bearer(handle: Int, cell: Int? = null) = PropertyBearer(ItemKey(handle), cell)

    /** What becomes of the second item when it is given [properties] of the first. */
    private inline fun <reified T : BoardItem> copied(from: BoardItem, to: T, vararg properties: ItemProperty): T {
        val result = Board().edited {
            listOf(from, to).forEach(::add)
        }.withPropertiesCopied(bearer(0), listOf(bearer(1)), properties.toSet())
        assertEquals(emptyMap(), result.refused)
        assertEquals(from, result.board.items[0])
        return result.board.items[1] as T
    }

    @Test
    fun itemsOfOtherKindsShareProperties() {
        val arc = TrackArc(nextId(), Point.ZERO, Point(5, 5), Point(10, 0), 1, Layer.FRONT_COPPER)
        assertEquals(PropertyOwner.TRACK, PropertyOwner.of(arc))
        assertEquals(400_000, copied(track(400_000), arc, ItemProperty.LINE_WIDTH).width)
        assertEquals(400_000, copied(track(400_000), shape(), ItemProperty.LINE_WIDTH).graphic.stroke.width)
        assertEquals(400_000, copied(track(400_000), track(), ItemProperty.LINE_WIDTH).width)
        assertTrue(ItemProperty.between(PropertyOwner.VIA, PropertyOwner.TEXT).isEmpty())
        assertTrue(ItemProperty.between(PropertyOwner.TRACK, PropertyOwner.TEXT).isEmpty())
        assertTrue(ItemProperty.between(PropertyOwner.TABLE, PropertyOwner.CELL).isEmpty())
        assertTrue(ItemProperty.between(PropertyOwner.ZONE, PropertyOwner.RULE_AREA).isEmpty())
    }

    @Test
    fun whatOnlyOneKindHasStaysThere() {
        val shape = shape()
        assertEquals(shape, copied(track(layer = Layer.IN_1), shape, ItemProperty.TRACK_LAYER, ItemProperty.LAYER))
        assertEquals(setOf(PropertyOwner.VIA), ItemProperty.VIA_DIAMETER.owners)
        assertEquals(setOf(PropertyOwner.SHAPE), ItemProperty.FILL.owners)
        assertFalse(PropertyOwner.TRACK in ItemProperty.LAYER.owners)
        assertEquals(Layer.IN_1, copied(track(layer = Layer.IN_1), track(), ItemProperty.TRACK_LAYER).layer)
    }

    @Test
    fun everyKindHasSomethingToCopy() {
        for (owner in PropertyOwner.entries) assertTrue(ItemProperty.entries.any { owner in it.owners }, "$owner")
        assertTrue(ItemProperty.entries.none { PropertyOwner.ZONE in it.owners && PropertyOwner.RULE_AREA in it.owners })
        assertNull(PropertyOwner.of(Group(nextId(), "", emptyList())))
        val area = Zone(nextId(), null, LayerSet.of(Layer.FRONT_COPPER), rule = RuleArea())
        assertEquals(PropertyOwner.RULE_AREA, PropertyOwner.of(area))
        assertFalse(
            checkNotNull(copied(area.copy(rule = RuleArea(forbidsVias = false)), area, ItemProperty.FORBIDDEN_VIAS).rule).forbidsVias,
        )
    }

    @Test
    fun placeAndNetAreNotCopied() {
        val target = track(start = Point(900_000, 900_000), net = 3)
        val all = ItemProperty.entries.toTypedArray()
        val from = track(400_000, Layer.IN_1, Point(100_000, 100_000), net = 2)
        assertEquals(target.copy(width = 400_000, layer = Layer.IN_1), copied(from, target, properties = all))
    }

    @Test
    fun whatIsTheSameIsNoChange() {
        for ((from, to) in listOf(track() to track(), text() to text())) {
            assertTrue(copyOfProperties(from, to, ItemProperty.entries.toSet()).changed.isEmpty())
        }
        val board = Board().edited { listOf(track(), track()).forEach(::add) }
        assertTrue(board === board.withPropertiesCopied(bearer(0), listOf(bearer(1))).board)
    }

    @Test
    fun cellsTakeOverTextProperties() {
        val table = BoardTable(nextId(), TableBody(listOf(9, 9), listOf(9), listOf(cell(50_000), cell(10_000))), Layer.FRONT_SILK)
        val board = Board().edited { listOf(table, text()).forEach(::add) }
        val copied = board.withPropertiesCopied(bearer(0, 0), listOf(bearer(0, 1), bearer(1)), setOf(ItemProperty.TEXT_THICKNESS)).board
        assertEquals(listOf(50_000, 50_000), (copied.items[0] as BoardTable).body.cells.map { it.box.content.format.thickness })
        assertEquals(50_000, (copied.items[1] as BoardText).content.format.thickness)
    }

    @Test
    fun partsOfFootprintsGiveAndTake() {
        val pads = List(2) {
            Pad(nextId(), "$it", Pad.Kind.SURFACE, Point.ZERO, PadStack(PadShape()), LayerSet.of(Layer.FRONT_COPPER), clearance = 7 * it)
        }
        val field = FootprintField("Reference", text(), isVisible = false)
        val fields = listOf(field, field.copy(name = "Value", isVisible = true, text = text(TextFormat(Point(1, 2)))))
        val footprint = Footprint(nextId(), LibraryId("", ""), Layer.FRONT_COPPER, pads = pads, fields = fields)
        val board = Board().edited { listOf(footprint, text(TextFormat(Point(3, 4)))).forEach(::add) }
        fun part(part: ItemKey.Part, index: Int) = PropertyBearer(ItemKey(0, part, index))
        val padded = board.withPropertiesCopied(
            part(ItemKey.Part.PAD, 1),
            listOf(part(ItemKey.Part.PAD, 0)),
            setOf(ItemProperty.PAD_CLEARANCE),
        )
        assertEquals(7, (padded.board.items.find(ItemKey(0, ItemKey.Part.PAD, 0)) as Pad).clearance)
        val properties = setOf(ItemProperty.VISIBILITY, ItemProperty.TEXT_WIDTH)
        val written = board.withPropertiesCopied(
            part(ItemKey.Part.FIELD, 1),
            listOf(part(ItemKey.Part.FIELD, 0), bearer(1)),
            properties,
        ).board
        val changed = (written.items[0] as Footprint).fields[0]
        assertEquals(
            Triple("Reference", true, Point(1, 100_000)),
            Triple(changed.name, changed.isVisible, changed.text.content.format.size),
        )
        assertEquals(Point(1, 4), (written.items[1] as BoardText).content.format.size)
    }

    @Test
    fun theModeOfAZoneOpensItToOtherProperties() {
        val properties = arrayOf(ItemProperty.HATCH_WIDTH, ItemProperty.ZONE_MODE)
        val hatched = zone(ZoneStyle.Mode.HATCH, 500_000)
        val solid = zone(ZoneStyle.Mode.SOLID, 200_000)
        val now = copied(hatched, solid, properties = properties)
        assertEquals(hatched.style, now.style)
        assertFalse(now.isFilled)
        val back = copied(solid, hatched, properties = properties)
        assertEquals(hatched.style.copy(mode = ZoneStyle.Mode.SOLID), back.style)
    }

    @Test
    fun whatIsCopiedTogetherHasToBeRightTogether() {
        val from = via(400_000, 200_000)
        val to = via(600_000, 500_000)
        val now = copied(from, to, ItemProperty.VIA_DIAMETER, ItemProperty.VIA_DRILL)
        assertEquals(400_000 to 200_000, now.width() to now.drill)
        val board = Board().edited { listOf(from, to).forEach(::add) }
        val refused = board.withPropertiesCopied(bearer(0), listOf(bearer(1)), setOf(ItemProperty.VIA_DIAMETER))
        assertEquals(mapOf(bearer(1) to ItemProperty.VIA_DIAMETER), refused.refused)
        assertEquals(to, refused.board.items[1])
    }

    @Test
    fun aShapeThatLeavesTheCopperLosesItsNet() {
        val pour = shape().copy(layer = Layer.FRONT_COPPER, net = 4)
        assertEquals(0, copied(text(), pour, ItemProperty.LAYER).net)
        val target = AlignmentTarget(nextId(), Point.ZERO, Layer.EDGE_CUTS)
        assertEquals(4, copied(target.copy(layer = Layer.BACK_COPPER), pour, ItemProperty.LAYER).net)
    }
}
