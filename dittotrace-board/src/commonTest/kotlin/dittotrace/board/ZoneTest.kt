package dittotrace.board

import dittotrace.geometry.PolygonSet
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals

class ZoneTest {
    private val zone = Zone(
        Uuid.parse("00000000-0000-0000-0000-000000000001")!!,
        outline = null,
        LayerSet.of(listOf(Layer.BACK_COPPER, Layer.FRONT_COPPER)),
        net = 1,
        fills = mapOf(Layer.FRONT_COPPER to ZoneFill(PolygonSet()), Layer.BACK_COPPER to ZoneFill(PolygonSet())),
    )

    @Test
    fun thievingCopperHasNoNetAndOneLayer() {
        val thieving = zone.withStyle(ZoneStyle(mode = ZoneStyle.Mode.THIEVING))
        assertEquals(Nets.NONE, thieving.net)
        assertEquals(LayerSet.of(Layer.FRONT_COPPER), thieving.layers)
        assertEquals(setOf(Layer.FRONT_COPPER), thieving.fills.keys)
    }

    @Test
    fun otherCopperKeepsItsNetAndLayers() {
        val hatched = zone.withStyle(ZoneStyle(mode = ZoneStyle.Mode.HATCH))
        assertEquals(zone.net to zone.layers, hatched.net to hatched.layers)
    }
}
