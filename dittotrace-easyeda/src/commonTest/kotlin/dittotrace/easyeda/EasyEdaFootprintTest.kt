package dittotrace.easyeda

import dittotrace.board.BoardShape
import dittotrace.board.Drill
import dittotrace.board.FileModel
import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.files.readFootprint
import dittotrace.board.files.writeFootprint
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.box
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.step.StepFile
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EasyEdaFootprintTest {
    private fun part(vararg shapes: String) = assertIs<EasyEdaAnswer.Found>(EasyEda.read(Answers.part(shapes.toList()))).part

    private fun pad(shape: String): Pad = part(shape).footprint.pads.single()

    private fun Footprint.on(layer: Layer) = drawings.filterIsInstance<BoardShape>().filter { it.layer == layer }

    @Test
    fun sizesAreThoseThatWereDrawn() {
        val pad = pad("PAD~RECT~3990~3005~5.9055~3.937~1~~A(1)~0~~90~id~0~~Y~0~0~0.2~3990,3005")
        assertEquals("1", pad.number)
        assertEquals(Point(-2_540_000, 1_270_000), pad.at)
        assertEquals(Point(1_500_000, 1_000_000), pad.stack.main.size)
        assertEquals(PadShape.Kind.RECTANGLE, pad.stack.main.kind)
        assertEquals(90.0, pad.angle.degrees)
        assertEquals(Pad.Kind.SURFACE, pad.kind)
        assertTrue(Layer.FRONT_PASTE in pad.layers)
        assertNull(pad.maskMargin)
        assertNull(pad.pasteMargin)
    }

    @Test
    fun aPadWithoutPasteHasNone() {
        val pad = pad("PAD~RECT~3990~3005~5.9~3.9~1~~1~0~~0~id~0~~Y~0~-393.7008~0.3937~3990,3005")
        assertTrue(Layer.FRONT_PASTE !in pad.layers)
        assertNull(pad.pasteMargin)
        assertEquals(100_000, pad.maskMargin)
    }

    @Test
    fun holesAndSlots() {
        val round = pad("PAD~ELLIPSE~4000~3000~5.9055~5.9055~11~~2~1.7717~~90~id~0~~Y~0~0~0.2~4000,3000")
        assertEquals(Pad.Kind.PLATED_HOLE, round.kind)
        assertEquals(PadShape.Kind.CIRCLE, round.stack.main.kind)
        assertEquals(Drill(Point(900_000, 900_000)), round.stack.drill)
        // The ends of the slot are as they lie on the board: turned back by the turn of the pad, it goes from left to right.
        val slot = pad("PAD~OVAL~4000~3000~7.874~3.937~11~~2~1.1811~~90~id~5.9055~4000 2998.2284 4000 3001.7716~Y~0~0~0.2~4000,3000")
        assertEquals(Drill(Point(1_500_000, 600_000), isSlot = true), slot.stack.drill)
        val bare = pad("PAD~ELLIPSE~4000~3000~5.9055~5.9055~11~~2~1.7717~~0~id~0~~N~0~0~0.2~4000,3000")
        assertEquals(Pad.Kind.HOLE, bare.kind)
        val hole = pad("HOLE~4000~3000~1.378~id~0")
        assertEquals(Drill(Point(700_000, 700_000)), hole.stack.drill)
        assertEquals(Pad.Kind.HOLE, hole.kind)
        val via = pad("VIA~4000~3000~2.3622~~0.5906~id~0")
        assertEquals(Point(600_000, 600_000), via.stack.main.size)
        assertEquals(Drill(Point(300_000, 300_000)), via.stack.drill)
        assertEquals(LayerSet.ALL_COPPER, via.layers)
    }

    /** This one is an L, whose middle is not on its copper. */
    @Test
    fun polygonsStandOnTheirOwnCopper() {
        val l = "3990 3010 3990 2990 3992 2990 3992 3008 4010 3008 4010 3010"
        val pad = pad("PAD~POLYGON~4000~3000~20~20~1~~1~0~$l~90~id~0~~Y~0~0~0.2~4000,3000")
        assertEquals(PadShape.Kind.CUSTOM, pad.stack.main.kind)
        assertTrue(pad.at.x < -2_000_000 || pad.at.y > 2_000_000, "${pad.at}")
        assertEquals(0.0, pad.angle.degrees)
        val box = pad.stack.main.primitives.single().figure.moved(pad.at).box()
        assertEquals(Box(-2_540_000, -2_540_000, 2_540_000, 2_540_000), box)
    }

    @Test
    fun drawingsGoToTheirLayers() {
        val read = part(
            "PAD~RECT~4000~3000~5~5~1~~1~0~~0~id~0~~Y~0~0~0.2~4000,3000",
            "TRACK~0.6~3~~3990 2990 4010 2990 4010 3010~id~0",
            "CIRCLE~4000~3000~2~1~12~id~0",
            "ARC~1~3~~M 3990 3000 A 10 10 0 0 1 4010 3000~~id~0",
            "RECT~3995~2995~10~10~4~id~0~1~none",
            "SOLIDREGION~99~~M 3988 2988 L 4012 2988 L 4012 3012 L 3988 3012 Z~solid~id~~~~0",
            "SOLIDREGION~5~~M 3999 2999 L 4001 2999 L 4001 3001 L 3999 3001 Z~solid~id~~~~0",
            "TEXT~L~3990~3000~0.6~0~0~3~~4~HELLO~M 0 0~~id~0",
            "TEXT~P~3990~3000~0.6~0~0~3~~4~U1~M 0 0~~id~0",
            "TRACK~1~77~~0 0 1 1~id~0",
            "ODD~1~2",
        )
        val footprint = read.footprint
        assertEquals(3, footprint.on(Layer.FRONT_SILK).size)
        assertIs<Figure.Arc>(footprint.on(Layer.FRONT_SILK).last().figure)
        assertIs<Figure.Circle>(footprint.on(Layer.COMMENTS).single().figure)
        assertIs<Figure.Rectangle>(footprint.on(Layer.BACK_SILK).single().figure)
        assertEquals(Fill.NONE, footprint.on(Layer.FRONT_FABRICATION).single().graphic.fill)
        assertEquals(Fill.Kind.OUTLINE, footprint.on(Layer.FRONT_PASTE).single().graphic.fill.kind)
        val courtyard = footprint.on(Layer.FRONT_COURTYARD).single().figure.box()
        assertEquals(Box(-3_300_000, -3_300_000, 3_300_000, 3_300_000), courtyard)
        assertEquals("REF**", footprint.reference)
        assertEquals("MADE-2", footprint.value)
        assertEquals(
            listOf("TRACK (1) of the footprint could not be read.", "ODD (1) of the footprint could not be read."),
            read.notices.take(2),
        )
        val again = readFootprint(writeFootprint(footprint)).value
        assertEquals(footprint.pads.size, again.pads.size)
        assertEquals(footprint.drawings.size, again.drawings.size)
    }

    @Test
    fun theModelStandsWhereItsOutlineIs() {
        val node = """SVGNODE~{"attrs":{"uuid":"abc","title":"BOX~1","c_origin":"4006,3011","z":"-3.937","c_rotation":"0,0,90"},""" +
            """"childNodes":[{"attrs":{"points":"3990 2990 4010 2990 4010 3030 3990 3030"}}]}"""
        val read = part("PAD~RECT~4000~3000~5~5~1~~1~0~~0~id~0~~Y~0~0~0.2~4000,3000", node)
        val model = assertNotNull(read.model)
        assertEquals("BOX~1", model.title)
        assertEquals(0.0, model.at.x)
        assertEquals(-2.54, model.at.y, 1e-9)
        assertEquals(-1.0, model.at.z, 1e-4)
        assertEquals(270.0, model.rotation.z)
        assertTrue(model.step.address.endsWith("/abc"))
        // Its box goes from -1 to 3, from 0 to 2 and from -1 to 5, and a quarter turn against the clock puts the middle at -1 and 1.
        val points = listOf("-1.,0.,-1.", "3.,2.,5.").mapIndexed { i, at ->
            "#${2 * i + 2}=CARTESIAN_POINT('',($at));#${2 * i + 1}=VERTEX_POINT('',#${2 * i + 2});"
        }
        val file = StepFile.read("ISO-10303-21;DATA;${points.joinToString("")}ENDSEC;".encodeToByteArray())
        val put = assertIs<FileModel>(read.footprintWithModel("models/abc.step", file).models.single())
        assertEquals(
            listOf(1.0, -3.54, 0.0),
            listOf(put.place.offset.x, put.place.offset.y, put.place.offset.z).map {
                (it * 1000).roundToInt() /
                    1000.0
            },
        )
    }
}
