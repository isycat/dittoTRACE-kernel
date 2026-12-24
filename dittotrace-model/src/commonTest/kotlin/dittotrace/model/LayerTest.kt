package dittotrace.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val F_CU = Layer.FRONT_COPPER
private val B_CU = Layer.BACK_COPPER
private val IN_3 = Layer.inner(3)
private val IN_4 = Layer.inner(4)

private fun names(layers: Iterable<Layer>) = layers.joinToString(" ") { it.fileName }

private fun set(names: String) = LayerSet.of(names.split(' ').map(Layer::ofFileName))

class LayerTest {
    @Test
    fun copperLayers() {
        assertTrue(F_CU.isCopper && B_CU.isCopper && Layer.IN_1.isCopper)
        assertFalse(Layer.UNDEFINED.isCopper || Layer(-2).isCopper || Layer.FRONT_SILK.isCopper)
        assertFalse(F_CU.isBelow(B_CU) || Layer.IN_1.isBelow(B_CU) || B_CU.isBelow(B_CU))
        assertTrue(Layer.IN_1.isBelow(F_CU) && Layer.IN_2.isBelow(F_CU) && B_CU.isBelow(F_CU))
    }

    @Test
    fun flipLset() {
        assertEquals(B_CU + IN_3 + IN_4, (F_CU + Layer.IN_1 + Layer.IN_2).flipped(6))
        assertEquals(F_CU + Layer.IN_1 + Layer.IN_2, (B_CU + IN_3 + IN_4).flipped(6))
        val sided = set("F.SilkS B.Mask F.Adhes B.Paste F.CrtYd B.Fab Edge.Cuts User.3")
        assertEquals(set("B.SilkS F.Mask B.Adhes F.Paste B.CrtYd F.Fab Edge.Cuts User.3"), sided.flipped())
        assertEquals(sided, sided.flipped().flipped())
    }

    @Test
    fun namesGoBothWays() {
        assertEquals(96, LayerSet.ALL.size)
        for (layer in LayerSet.ALL) assertEquals(layer, Layer.ofFileName(layer.fileName))
        assertEquals("F.Cu B.Cu In1.Cu In30.Cu User.1 User.45", names(listOf(0, 2, 4, 62, 39, 127).map(::Layer)))
        assertEquals(Layer.UNDEFINED, Layer.ofFileName("In31.Cu"))
    }

    @Test
    fun lsetConstructorFromList() {
        val set = F_CU + Layer.IN_1 + Layer.IN_2
        assertEquals(3, set.size)
        assertTrue(F_CU in set && Layer.IN_1 in set && Layer.IN_2 in set)
        assertEquals(1, LayerSet.of(F_CU).size)
        assertTrue(LayerSet.of(listOf(Layer.UNDEFINED)).isEmpty())
    }

    @Test
    fun lsetContains() {
        val set = F_CU + Layer.IN_1 + Layer.IN_2
        assertFalse(Layer.IN_30 in set || Layer.UNDEFINED in set)
        val wide = set + Layer.user(14)
        assertTrue(wide.containsAll(set))
        assertFalse(set.containsAll(wide))
        assertEquals(set, wide - Layer.user(14))
    }

    @Test
    fun lsetSequenceGeneration() {
        assertEquals(listOf(F_CU, Layer.IN_1, Layer.IN_2), (F_CU + Layer.IN_1 + Layer.IN_2).toList())
    }

    @Test
    fun lsetFormatting() {
        assertEquals("00000000_00000000_00000000_00000051", (F_CU + Layer.IN_1 + Layer.IN_2).toHex())
        assertEquals("80000000_00000000_00000000_00000001", (F_CU + Layer.user(45)).toHex())
    }

    @Test
    fun lsetManipulations() {
        val set = F_CU + Layer.IN_1 + Layer.IN_2
        assertNull(set.single())
        assertNull(LayerSet.NONE.single())
        assertTrue(set.flipped(4).containsAll(B_CU + Layer.IN_1))
        assertEquals(F_CU, LayerSet.of(F_CU).single())
        assertEquals(B_CU, LayerSet.of(F_CU).flipped().single())
    }

    @Test
    fun lsetStaticMasks() {
        assertTrue(LayerSet.INNER_COPPER.containsAll(Layer.IN_1 + Layer.IN_30))
        assertFalse(LayerSet.INNER_COPPER.intersects(F_CU + B_CU))
        assertEquals(32, LayerSet.ALL_COPPER.size)
        assertEquals(LayerSet.ALL_COPPER, LayerSet.copper(32))
        assertEquals("F.Cu In1.Cu In2.Cu B.Cu", names(LayerSet.copper(4).copperStack()))
        assertEquals("F.Cu", names(LayerSet.copper(1)))
        assertEquals(
            LayerSet.ALL,
            LayerSet.ALL_COPPER or LayerSet.TECHNICAL or LayerSet.USER or LayerSet.USER_DEFINED or LayerSet.of(Layer.RESCUE),
        )
    }

    @Test
    fun lsetSeqBaseCase() {
        assertEquals("F.Cu B.Cu In1.Cu In2.Cu", names(set("B.Cu F.Cu In2.Cu In1.Cu")))
        assertEquals("", names(LayerSet.NONE))
    }

    @Test
    fun lsetSeqStackupTop2BottomBaseCase() {
        val set = set("F.Cu B.Cu In1.Cu In2.Cu F.SilkS B.SilkS Edge.Cuts Margin Dwgs.User")
        assertEquals("Edge.Cuts Margin Dwgs.User F.SilkS F.Cu In1.Cu In2.Cu B.Cu B.SilkS", names(set.topToBottom()))
        assertEquals("F.SilkS Edge.Cuts Margin Dwgs.User F.Cu In1.Cu In2.Cu B.Cu B.SilkS", names(set.topToBottom(Layer.FRONT_SILK)))
    }

    @Test
    fun lsetSeqStackupForPlottingBaseCase() {
        val set = set("F.Cu B.Cu In1.Cu In2.Cu F.SilkS B.SilkS Edge.Cuts Margin User.1 User.2")
        assertEquals("B.Cu B.SilkS In2.Cu In1.Cu F.Cu F.SilkS User.2 User.1 Margin Edge.Cuts", names(set.plotOrder()))
    }

    @Test
    fun displayPutsCopperFirst() {
        assertEquals(
            "F.Cu In1.Cu B.Cu F.Mask B.Mask Edge.Cuts User.2",
            names(set("User.2 Edge.Cuts B.Mask F.Mask B.Cu In1.Cu F.Cu").displayOrder()),
        )
    }

    @Test
    fun layersCountedThroughTheStack() {
        assertEquals(6, copperLayersBetween(F_CU, B_CU, 6))
        assertEquals(6, copperLayersBetween(B_CU, F_CU, 6))
        assertEquals(1, copperLayersBetween(Layer.IN_1, Layer.IN_1, 6))
        assertEquals(3, copperLayersBetween(IN_3, B_CU, 6))
        assertTrue(isBetween(Layer.IN_1, B_CU, IN_4) && isBetween(B_CU, Layer.IN_1, B_CU))
        assertFalse(isBetween(F_CU, Layer.IN_2, IN_3) || isBetween(F_CU, B_CU, Layer.FRONT_SILK))
    }
}
