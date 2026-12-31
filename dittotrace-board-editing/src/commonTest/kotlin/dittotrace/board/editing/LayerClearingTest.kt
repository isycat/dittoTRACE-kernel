package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardLayers
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.files.readBoard
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.plus
import dittotrace.testkit.kicadFile
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class LayerClearingTest {
    private val random = Random(1)

    @Test
    fun openingsInAMaskCloseWithIt() {
        val board = readBoard(kicadFile("qa/data/pcbnew/api_kitchen_sink.kicad_pcb")).value
        val open = listOf(
            "f0d13343-ad3f-4a47-aba7-e70711c71e3f",
            "a5054360-9a44-42b3-8994-84b572b6d18c",
            "0c07eb2c-c5db-4f8e-8275-48f152e9e126",
        ).map { board.handles.getValue(Uuid.parse(it)!!) }
        assertEquals(setOf(Layer.FRONT_COPPER + Layer.FRONT_MASK), open.map { board.items[it].layers }.toSet())
        val cleared = board.withoutItemsOn(Layer.FRONT_MASK)
        assertEquals(setOf(LayerSet.of(Layer.FRONT_COPPER)), open.map { cleared.items[it].layers }.toSet())
    }

    @Test
    fun whatIsOnOtherLayersTooStaysThere() {
        val inner = Layer.inner(1)
        fun track(layer: Layer) = TrackSegment(Uuid.random(random), Point.ZERO, Point(5000, 0), 100, layer)
        fun via(kind: Via.Kind, last: Layer) = Via(Uuid.random(random), Point.ZERO, PadStack(PadShape()), kind, last = last)
        val zone = Zone(Uuid.random(random), Polygon(mutableListOf()), Layer.FRONT_COPPER + inner)
        val items = listOf(
            track(Layer.FRONT_COPPER),
            track(inner),
            via(Via.Kind.THROUGH, Layer.BACK_COPPER),
            via(Via.Kind.BLIND, inner),
            via(Via.Kind.BLIND, Layer.inner(2)),
            zone,
        )
        val board = Board(layers = BoardLayers(LayerSet.copper(4))).edited { items.forEach(::add) }.withoutItemsOn(inner)
        assertEquals(listOf(items[0], items[2], items[4]), board.all<BoardItem>().filter { it !is Zone }.toList())
        assertEquals(LayerSet.of(Layer.FRONT_COPPER), board.all<Zone>().single().layers)
    }
}
