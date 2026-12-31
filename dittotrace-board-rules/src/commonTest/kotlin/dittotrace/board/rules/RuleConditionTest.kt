package dittotrace.board.rules

import dittotrace.board.Net
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.model.Layer
import dittotrace.nets.NetClass
import dittotrace.nets.NetClasses
import dittotrace.testkit.assertClose
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RuleConditionTest {
    private val empty = Asked("")

    private fun works(text: String) = assertNotNull(RuleCondition.parse(text).condition, text)

    private fun fails(text: String) {
        val parsed = RuleCondition.parse(text)
        assertNull(parsed.condition, text)
        assertTrue(parsed.faults.isNotEmpty(), text)
    }

    @Test
    fun calculates() {
        val expected = mapOf(
            "10mm + 20 mm" to 30e6, "3*(7+8)" to 45.0, "3*7+8" to 29.0, "(3*7)+8" to 29.0, "1mm" to 1e6, "   1 +  2 " to 3.0,
            "1.5 + 0.2 + 0.1" to 1.8, "3 - 10" to -7.0, "1 + 2 + 10 + 1000.05" to 1013.05, "1 + 2 - 4 * 20 / 2" to -37.0,
            "-(1 + (2 - 4)) * 20.8 / 2" to 10.4, "+2 - 1" to 1.0, "(2 || 0) == 1" to 1.0, "(7 || 0) + 5" to 6.0,
        )
        for ((text, value) in expected) assertClose(value, empty.value(text).number, 1e-9)
        for ((text, value) in mapOf("1" to 1.0, "1.5" to 1.5, "1,5" to 1.5, "(1)" to 1.0)) {
            assertEquals(value, RuleCondition.calculate(text, RuleUnits.NONE).value, text)
        }
        fails("10mm + 20)")
    }

    @Test
    fun readsWhatItemsAre() {
        val board = board(
            "(net 1 \"net1\") (net 2 \"net2\") (segment (start 0 0) (end 1 0) (width 0.254) (layer \"F.Cu\") (net 1))" +
                "(segment (start 0 0) (end 1 0) (width 0.508) (layer \"F.Cu\") (net 2))",
        )
        val classes = NetClasses(
            NetClass("Default"),
            mapOf("HV_LINE" to NetClass("HV_LINE"), "otherClass" to NetClass("otherClass")),
            labels = mapOf("net1" to setOf("HV_LINE"), "net2" to setOf("otherClass")),
        )
        val asked = Asked(facts(board, classes))
        val (a, b) = asked.items.filterIsInstance<TrackItem>()
        asked.check("A.type == 'Pad' && B.type == 'Pad' && (A.existsOnLayer('F.Cu'))", false, a, b)
        asked.check("A.Width > B.Width", false, a, b)
        assertEquals(762_000.0, asked.value("A.Width + B.Width", a, b).number)
        assertEquals("HV_LINE", asked.value("A.Netclass", a, b).text)
        assertEquals(1.0, asked.value("A.Netclass + 1.0mm / 1mm", a, b).number)
        for (
        text in listOf(
            "A.Net_Class == 'HV_LINE'",
            "(A.Netclass == 'HV_LINE') && (B.netclass == 'otherClass') && (B.netclass != 'F.Cu')",
            "A.hasNetclass('HV_LINE')",
            "A.hasNetclass('HV_*')",
            "A.existsOnLayer(B.Layer)",
            "A.type == 'Track' && B.type == 'Track' && A.layer == 'F.Cu'",
            "(A.type == 'Track') && (B.type == 'Track') && (A.layer == 'F.Cu')",
            "A.Width == 10mil",
        )
        ) {
            asked.check(text, true, a, b)
        }
        asked.check("A.type == 'Via' && A.isMicroVia()", false, a, b)
    }

    @Test
    fun readsNumbersOfItems() {
        val zone = "(zone (net 0) (net_name \"\") (layer \"F.Cu\") (hatch edge 0.5) (priority 7) (min_thickness 0.25)" +
            "(fill (mode hatch) (hatch_orientation 45) (island_removal_mode 2) (island_area_min 2)) %s" +
            "(polygon (pts (xy 0 0) (xy 9 0) (xy 9 9))))"
        val asked = Asked(
            zone.replace("%s", "") + "(gr_ellipse (center 0 0) (major_radius 2) (minor_radius 1) (rotation_angle 30)" +
                "(stroke (width 0.1) (type solid)) (fill no) (layer \"F.SilkS\"))" +
                "(footprint \"a:b\" (layer \"F.Cu\") (at 0 0) (solder_paste_margin_ratio 0.125))" +
                "(footprint \"a:c\" (layer \"F.Cu\") (at 0 0))",
        )
        val area = asked.item(ItemKind.ZONE)
        asked.check("A.Priority == 7", true, area)
        asked.check("A.Hatch_Orientation == 45deg", true, area)
        asked.check("A.Minimum_Island_Area == 2000000000000", true, area)
        asked.check("A.Ellipse_Rotation == 30deg", true, asked.item(ItemKind.SHAPE))
        val (withRatio, without) = asked.items.filter { it.kind == ItemKind.FOOTPRINT }
        asked.check("A.Solderpaste_Margin_Ratio_Override == 0.125", true, withRatio)
        asked.check("A.Solderpaste_Margin_Ratio_Override == null", true, without)
        val ruleArea =
            Asked(zone.replace("%s", "(keepout (tracks allowed) (vias allowed) (pads allowed) (copperpour allowed) (footprints allowed))"))
        ruleArea.check("A.Priority == 7", false, ruleArea.item(ItemKind.ZONE))
    }

    @Test
    fun readsTexts() {
        val asked = Asked(
            footprint("R1", "4k7", "(pad \"2\" smd rect (at 0 0) (size 1 1) (layers \"F.Cu\"))") +
                "(gr_text \"4k7\" (at 0 0) (layer \"F.SilkS\") (effects (font (size 1 1))))" +
                "(gr_text \"say {dblquote}hi{dblquote}\" (at 0 0) (layer \"F.SilkS\") (effects (font (size 1 1))))",
        )
        val pad = asked.item(ItemKind.PAD)
        asked.check("A.Pad_Number == '2'", true, pad)
        asked.check("A.Pad_Number == 2", true, pad)
        val footprint = asked.item(ItemKind.FOOTPRINT)
        asked.check("A.Reference == 'R1'", true, footprint)
        asked.check("A.getField('Value') > 3300", true, footprint)
        asked.check("A.getField('Value') > 3k3", true, footprint)
        val (first, second) = asked.items.filter { it.kind == ItemKind.TEXT && it.parent == null }
        asked.check("A.Text == '4k7'", true, first)
        asked.check("A.Text != '4700'", true, first)
        asked.check("A.Text == 4700", true, first)
        asked.check("A.Text < 1", false, first)
        asked.check("A.Text == 'say {dblquote}hi{dblquote}'", true, second)
        asked.check("A.Text == 'say \"hi\"'", false, second)
    }

    @Test
    fun knowsOlderNamesOfProperties() {
        val asked = Asked("(segment (start 1 2) (end 3 4) (width 0.2) (layer \"F.Cu\") (net 0))")
        val track = asked.item(ItemKind.TRACK)
        for (
        text in listOf(
            "A.Origin_X == 1mm",
            "A.Origin_Y == 2mm",
            "A.Origin_X != A.End_X",
            "A.origin_y != A.End_Y",
            "A.Start_X == 1mm",
            "A.Start_Y == 2mm",
        )
        ) {
            asked.check(text, true, track)
        }
        fails("A.Shape")
    }

    @Test
    fun readsColours() {
        fun table(color: String) = Asked(
            "(table (column_count 1) (layer \"F.SilkS\") (border (external yes) (header yes) " +
                "(stroke (width 0.1) (type solid) (color $color)))" +
                "(separators (rows yes) (cols yes) (stroke (width 0.1) (type solid))) (column_widths 5) (row_heights 5)" +
                "(cells (table_cell \"x\" (start 0 0) (end 5 5) (margins 0 0 0 0) (span 1 1) (layer \"F.SilkS\") (effects (font (size 1 1))))))",
        )
        table("64 128 191 0.5019607843").run { check("A.Border_Color == 'rgba(64, 128, 191, 0.502)'", true, item(ItemKind.TABLE)) }
        table("255 0 0 1").run { check("A.Border_Color == 'rgb(255, 0, 0)'", true, item(ItemKind.TABLE)) }
    }

    @Test
    fun knowsClassesOfNetChains() {
        val board = board("(net 1 \"a\") (net 2 \"b\") (net 3 \"c\") ${track(1)} ${track(2)} ${track(3)}").let { board ->
            board.copy(
                nets = board.nets.edited {
                    for ((name, chain) in listOf("a" to "ChainOrphan", "b" to "ChainHS")) set(named(name), Net(name, chain))
                },
            )
        }
        val asked = Asked(facts(board, NetClasses(NetClass("Default"), chainClasses = mapOf("ChainHS" to "HighSpeed"))))
        val (orphan, classified, alone) = asked.items
        for (track in listOf(orphan, alone)) {
            asked.check("A.inNetChainClass('*')", false, track)
            asked.check("A.inNetChainClass('HighSpeed')", false, track)
        }
        asked.check("A.inNetChainClass('*')", true, classified)
        asked.check("A.inNetChainClass('HighSpeed')", true, classified)
        asked.check("A.inNetChainClass('High*')", true, classified)
        asked.check("A.inNetChainClass('LowSpeed')", false, classified)
        asked.check("A.hasNetChain()", true, orphan)
        asked.check("A.hasNetChain()", false, alone)
        asked.check("A.inNetChain('Chain*')", true, orphan)
    }

    private fun track(net: Int) = "(segment (start 0 0) (end 1 0) (width 0.2) (layer \"F.Cu\") (net $net))"

    @Test
    fun findsStackedMicrovias() {
        fun micro(x: Int, from: String, to: String) = "(via micro (at $x 0) (size 0.25) (drill 0.1) (layers \"$from\" \"$to\") (net 0))"
        val through = "(via (at 0 0) (size 0.6) (drill 0.3) (layers \"F.Cu\" \"B.Cu\") (net 0))"
        val vias = micro(0, "F.Cu", "In1.Cu") + micro(0, "In1.Cu", "In2.Cu") + micro(10, "F.Cu", "In1.Cu") + through
        val asked = Asked(vias)
        val (upper, lower, lone, other) = asked.items.filterIsInstance<ViaItem>()
        asked.check("A.isStackedVia()", true, upper)
        asked.check("A.isStackedVia()", true, lower)
        asked.check("A.isStackedVia()", false, lone)
        asked.check("A.isStackedVia()", false, other)
        asked.check("A.isMicroVia() && !A.isStackedVia()", true, lone)
        val more = Asked(vias + micro(10, "In1.Cu", "In2.Cu"))
        for (i in listOf(2, 4)) more.check("A.isStackedVia()", true, more.items.filterIsInstance<ViaItem>()[i])
    }

    @Test
    fun asksParents() {
        val asked = Asked(footprint("J1", "", "(fp_text user \"J1\" (at 0 0) (layer \"F.SilkS\") (effects (font (size 1 1))))"))
        val text = asked.item { it.kind == ItemKind.TEXT && it.parent != null }
        asked.check("A.Parent.getField('Reference') == 'J1'", true, text)
        asked.check("A.Parent.getField('Reference') == A.Text", true, text)
        asked.check("A.Parent.Type == 'Footprint'", true, text)
        asked.check("A.Parent == 'J1'", true, text)
        asked.check("A.getField('Reference') == 'J1'", false, text)
        asked.check("A.Reference == 'J1'", true, text)
        asked.check("A.Reference == 'J2'", false, text)
        fails("A.Parent.bogusProperty")
        fails("A.bogus.Reference == 'J1'")
        fails("L.Parent.Type == 'Footprint'")
    }

    @Test
    fun knowsVariants() {
        val text = footprint("R1", "BaseVal", "(variant (name \"V1\") (dnp yes) (field (name \"Value\") (value \"VariantVal\")))")
        val plain = Asked(text)
        plain.check("A.Do_not_Populate == 0", true, plain.item(ItemKind.FOOTPRINT))
        plain.check("A.getField('Value') == 'BaseVal'", true, plain.item(ItemKind.FOOTPRINT))
        val variant = Asked(facts(board(text), variant = "V1"))
        variant.check("A.Do_not_Populate == 1", true, variant.item(ItemKind.FOOTPRINT))
        variant.check("A.getField('Value') == 'VariantVal'", true, variant.item(ItemKind.FOOTPRINT))
    }

    @Test
    fun knowsBothNamesOfLayers() {
        val asked =
            Asked(
                facts(
                    board(
                        "(gr_line (start 0 0) (end 1 0) (stroke (width 0.1) (type solid)) (layer \"F.Cu\"))",
                        "(0 \"F.Cu\" signal \"Top Copper\") (2 \"B.Cu\" signal)",
                    ),
                ),
            )
        asked.check("A.Layer == 'Top Copper'", true, asked.items[0])
        asked.check("A.Layer == 'F.Cu'", true, asked.items[0])
        asked.check("L.Layer == '*.Paste'", true, asked.items[0], layer = Layer.FRONT_PASTE)
        asked.check("L.Layer == '*.Paste'", false, asked.items[0], layer = Layer.FRONT_COPPER)
    }

    @Test
    fun knowsWhatCanBeAsked() {
        listOf("L == 'F.Cu'", "AB.isCoupledDiffPair()", "A.Parent.Reference == 'J1'", "A.Width == 1mm").forEach(::works)
        listOf("L.Width == 1mm", "AB.Width == A.Width", "AB.Parent.Reference == 'J1'").forEach(::fails)
    }

    @Test
    fun checksArgumentsOfFunctions() {
        listOf(
            "A.intersectsFrontCourtyard()", "A.intersectsFrontCourtyard('')", "A.memberOfFootprint('')", "A.fromTo('U1-1')",
            "A.intersectsFrontCourtyard(B.UnknownProperty)", "A.intersectsFrontCourtyard(B.Parent.unknownFunction())", "A.isPlated(1mm)",
            "A.existsOnLayer('F.Cu','B.Cu')", "A.fromTo('U1-1','U1-2','U1-3')", "A.existsOnLayer(A.Width, A.Width)",
        ).forEach(::fails)
        listOf("A.isPlated()", "A.existsOnLayer(A.Layer)").forEach(::works)
    }

    @Test
    fun takesArgumentsFromItems() {
        val asked = Asked(
            footprint(
                "U1",
                "",
                "(fp_rect (start 0 0) (end 4 4) (stroke (width 0.05) (type solid)) (fill no) (layer \"F.CrtYd\"))" + USER_TEXT,
            ) + footprint("U2", "", "(fp_line (start 0 0) (end 1 0) (stroke (width 0.05) (type solid)) (layer \"F.Fab\"))" + USER_TEXT),
        )
        val graphic = asked.item { it.kind == ItemKind.SHAPE && it.footprint?.reference == "U2" }
        val near = asked.item { it.kind == ItemKind.TEXT && it.footprint?.reference == "U1" }
        val other = asked.item { it.kind == ItemKind.TEXT && it.footprint?.reference == "U2" }
        for (
        text in listOf(
            "A.intersectsFrontCourtyard(B.Parent)",
            "A.intersectsCourtyard(B.Parent.Reference)",
            "A.intersectsFrontCourtyard(B.Parent.getField('Reference'))",
        )
        ) {
            assertTrue(works(text).needsPair, text)
            asked.check(text, true, graphic, near, Layer.FRONT_FABRICATION)
            asked.check(text, false, graphic, other, Layer.FRONT_FABRICATION)
            asked.check(text, true, graphic, near, Layer.FRONT_FABRICATION)
        }
    }

    @Test
    fun knowsWhenItNeedsPairs() {
        assertFalse(works("A.Width == 1mm").needsPair)
        assertTrue(works("B.Width == 1mm").needsPair)
        assertTrue(works("AB.isCoupledDiffPair()").needsPair)
        assertFalse(works("A.Reference == 'B.Width'").needsPair)
    }

    @Test
    fun holdsInEitherOrder() {
        val asked = Asked(track(0) + track(0).replace("F.Cu", "B.Cu"))
        val (a, b) = asked.items
        val question = RuleQuestion(RuleMemo(asked.facts), a, b, Layer.FRONT_COPPER)
        assertTrue(works("A.Layer == 'B.Cu' && B.Layer == 'F.Cu'").holds(question))
        fails("A.existsOnLayer(${List(64) { "'F.Cu'" }.joinToString()})")
    }

    private companion object {
        const val USER_TEXT = "(fp_text user \"x\" (at 0 0) (layer \"F.Fab\") (effects (font (size 1 1))))"

        fun footprint(reference: String, value: String, items: String = "") =
            "(footprint \"a:b\" (layer \"F.Cu\") (at 0 0) (property \"Reference\" \"$reference\" (at 0 0) (layer \"F.SilkS\"))" +
                "(property \"Value\" \"$value\" (at 0 0) (layer \"F.Fab\")) $items)"
    }
}
