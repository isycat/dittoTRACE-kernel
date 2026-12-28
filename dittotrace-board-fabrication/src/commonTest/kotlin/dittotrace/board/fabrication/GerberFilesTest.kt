package dittotrace.board.fabrication

import dittotrace.board.rules.RuleBook
import dittotrace.files.Json
import dittotrace.gerber.GerberFormat
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GerberFilesTest {
    private val plain = PlotOptions(GerberFormat(hasMacros = false))

    private fun layer(book: RuleBook, layer: Layer, plot: PlotOptions = PlotOptions()): ExportedFile =
        gerberFiles(book, GerberOptions(LayerSet.of(layer), plot = plot, hasJobFile = false), STAMP).single()

    private class Drawn(file: ExportedFile) {
        private val places = PLACE.findAll(file.text).map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()
        val width = places.maxOf { it.first } - places.minOf { it.first }
        val height = places.maxOf { it.second } - places.minOf { it.second }

        private companion object {
            val PLACE = Regex("X(-?\\d+)Y(-?\\d+)(?:I-?\\d+J-?\\d+)?D0[12]\\*")
        }
    }

    @Test
    fun eachLayerHasAFileAndTheJobFileNamesThem() {
        val book = book(via(), copper = 4)
        val options = GerberOptions(LayerSet.of(listOf(Layer.FRONT_COPPER, Layer.inner(1), Layer.EDGE_CUTS, Layer.FRONT_MASK)))
        val files = gerberFiles(book, options, STAMP)
        assertEquals(
            listOf("test-F_Cu.gbr", "test-In1_Cu.gbr", "test-F_Mask.gbr", "test-Edge_Cuts.gbr", "test-job.gbrjob"),
            files.map {
                it.name
            },
        )
        assertContains(files[1].text, "%TF.FileFunction,Copper,L2,Inr*%")
        assertContains(files[2].text, "%TF.FilePolarity,Negative*%")
        assertContains(files[3].text, "%TF.FileFunction,Profile,NP*%")
        val job = Json.parse(files.last().text) as Json.Object
        val listed = (job["FilesAttributes"] as Json.Array).items.map { ((it as Json.Object)["Path"] as Json.Text).value }
        assertEquals(files.dropLast(1).map { it.name }, listed)
        val copper = (job["MaterialStackup"] as Json.Array).items.map { it as Json.Object }.filter { it["Type"] == Json.Text("Copper") }
        assertEquals(listOf(4, 4), listOf(copper.size, copper.count { it["Thickness"] != null }))
        val old = gerberFiles(book, options.copy(hasOldExtensions = true, hasJobFile = false), STAMP)
        assertEquals(listOf("test-F_Cu.gtl", "test-In1_Cu.g1", "test-F_Mask.gts", "test-Edge_Cuts.gm1"), old.map { it.name })
    }

    @Test
    fun oldGerberSaysItsAttributesInComments() {
        val file = layer(book(via()), Layer.FRONT_COPPER, PlotOptions(GerberFormat(isExtended = false, hasNets = false)))
        assertContains(file.text, "G04 #@! TF.FileFunction,Copper,L1,Top*")
        assertFalse("%TF" in file.text)
    }

    @Test
    fun theMaskOfARoundedPadGrowsItsCorners() {
        val pad = "(pad \"1\" smd roundrect (at 0 0) (size 2 2) (layers \"F.Cu\" \"F.Mask\") (roundrect_rratio 0.125) " +
            "(solder_mask_margin 1))"
        val file = layer(book(footprint("R1", pad)), Layer.FRONT_MASK, plain)
        val size = Drawn(file)
        assertEquals(size.width, size.height)
        val radii = Regex("I(-?\\d+)J(-?\\d+)D01").findAll(file.text).map { it.groupValues }
            .map { (_, i, j) -> hypot(i.toDouble(), j.toDouble()) }.toList()
        assertEquals(4, radii.size)
        for (radius in radii) assertEquals(0.3125, radius / size.width, 1e-3)
    }

    @Test
    fun aPadWithoutCopperOnALayerKeepsItsMaskOpening() {
        val pad = "(pad \"1\" thru_hole circle (at 0 0) (size 2 2) (drill 1) (layers \"*.Cu\" \"*.Mask\") (net \"N1\") " +
            "(remove_unused_layers yes) (keep_end_layers no))"
        val track = "(segment (start 50 50) (end 55 50) (width 0.5) (layer \"B.Cu\") (net \"N1\"))"
        val book = book("(net 1 \"N1\")" + footprint("J1", pad) + track)
        fun hasPad(layer: Layer) = layer(book, layer).lines.any { it.endsWith("D03*") }
        val expected = listOf(false, true, true, true)
        assertEquals(expected, listOf(Layer.FRONT_COPPER, Layer.BACK_COPPER, Layer.FRONT_MASK, Layer.BACK_MASK).map(::hasPad))
    }

    @Test
    fun theMaskOfACustomPadCoversAllOfIt() {
        val shapes = "(options (clearance outline) (anchor circle)) (primitives (gr_poly (pts (xy 0.5 0.5) (xy 4.5 0.5) (xy 4.5 3.5) " +
            "(xy 0.5 3.5)) (width 0) (fill yes)))"
        val pad = "(pad \"1\" smd custom (at 0 0) (size 1 1) (layers \"F.Cu\" \"F.Mask\") (solder_mask_margin 0.2) $shapes)"
        val size = Drawn(layer(book(footprint("U1", pad)), Layer.FRONT_MASK, plain))
        assertTrue(size.width in 5_390_000..5_410_000, "${size.width}")
        assertTrue(size.height in 4_390_000..4_410_000, "${size.height}")
    }

    @Test
    fun masksGrowTogetherWhereTheBridgeWouldBeTooThin() {
        fun pad(x: Double) = "(pad \"1\" smd rect (at $x 0) (size 1 1) (layers \"F.Mask\"))"
        fun regions(gap: Double): Int {
            val book = book(footprint("R1", pad(0.0) + pad(1 + gap)), setup = "(solder_mask_min_width 0.2)")
            return layer(book, Layer.FRONT_MASK).lines.count { it == "G36*" }
        }
        assertEquals(1, regions(gap = 0.1))
        assertEquals(2, regions(gap = 0.3))
    }

    @Test
    fun theOutlineHasNoHolesFlashedIntoIt() {
        val pad = "(pad \"1\" thru_hole circle (at 0 0) (size 1.4 1.4) (drill 0.8) (layers \"*.Cu\" \"*.Mask\"))"
        val file = layer(book(footprint("J1", pad), setup = "(pcbplotparams (drillshape 2))"), Layer.EDGE_CUTS)
        assertFalse("D03*" in file.text)
    }

    @Test
    fun textsOfAScaledFootprintAreScaled() {
        val text = "(fp_text user \"TEXT\" (at 0 0) (layer \"F.SilkS\") (effects (font (size 1 1) (thickness 0.15))))"
        fun size(more: String) = Drawn(layer(book(footprint("U1", text, more = more)), Layer.FRONT_SILK))
        val plain = size("")
        val scaled = size("(transform (scale 2 2))")
        assertEquals(2.0, scaled.width.toDouble() / plain.width, 0.24)
        assertEquals(2.0, scaled.height.toDouble() / plain.height, 0.24)
    }

    @Test
    fun printIsClearedWhereTheMaskIsOpen() {
        val line = "(gr_line (start 45 50) (end 55 50) (stroke (width 0.2) (type solid)) (layer \"F.SilkS\"))"
        val book = book(line + footprint("R1", "(pad \"1\" smd rect (at 0 0) (size 1 1) (layers \"F.Cu\" \"F.Mask\"))"))
        assertFalse("%LPC*%" in layer(book, Layer.FRONT_SILK).text)
        val cleared = layer(book, Layer.FRONT_SILK, PlotOptions(keepsSilkOffOpenings = true)).text
        assertContains(cleared.substringAfter("%LPC*%").substringBefore("%LPD*%"), "D03*")
    }

    @Test
    fun plotOptionsComeFromTheBoard() {
        val setup = "(pcbplotparams (usegerberextensions no) (usegerberattributes no) (gerberprecision 5) (subtractmaskfromsilk yes))"
        val options = PlotOptions.of(book("", setup = setup).facts.board)
        assertEquals(5, options.format.decimals)
        assertFalse(options.format.isExtended)
        assertTrue(options.keepsSilkOffOpenings)
    }
}
