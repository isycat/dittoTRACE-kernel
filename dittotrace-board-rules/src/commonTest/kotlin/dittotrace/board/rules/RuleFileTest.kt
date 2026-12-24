package dittotrace.board.rules

import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Severity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RuleFileTest {
    private fun read(text: String) = RuleFile.read(text) { name -> LayerSet.of(LayerSet.ALL.filter { it.fileName == name }) }

    private fun rule(body: String) = read("(version 1)(rule test $body)")

    private fun works(body: String): Rule = rule(body).let { file ->
        assertEquals(emptyList(), file.faults, body)
        file.rules.single()
    }

    private fun fails(body: String, message: String) = rule(body).faults.let { faults ->
        assertTrue(faults.any { message in it.message }, "$body: $faults")
    }

    @Test
    fun readsWhatRulesSay() {
        val file = read(
            """
            (version 1)
            # A comment (with a bracket
            (rule "high voltage"
              (layer outer)
              (severity warning)
              (condition "A.NetClass == 'HV'")
              (constraint clearance (min 1.5mm) (opt (1mm + 1mm)))
              (constraint track_width (min 10mil) (max 0.1in)))
            (rule lengths (constraint skew (max 5ps) (within_diff_pairs)) (constraint via_count (max 2)))
            (rule places (layer "B.Cu") (constraint disallow via track) (constraint zone_connection none)
              (constraint min_resolved_spokes 3) (constraint hole_aspect_ratio (max 8.5)) (constraint track_angle (min 45))
              (constraint return_path (layer "In1.Cu") (net GND)))
            """,
        )
        assertEquals(emptyList(), file.faults)
        val (voltage, lengths, places) = file.rules
        assertEquals("high voltage", voltage.name)
        assertEquals(Severity.WARNING, voltage.severity)
        assertEquals(setOf(Layer.FRONT_COPPER, Layer.BACK_COPPER), voltage.layers.toSet())
        assertEquals("A.NetClass == 'HV'", voltage.condition?.text)
        assertEquals(listOf(Limits(1_500_000, 2_000_000), Limits(254_000, null, 2_540_000)), voltage.constraints.map { it.limits })
        assertEquals(
            Constraint(ConstraintKind.SKEW, Limits(most = 5_000_000), isTime = true, isWithinPairs = true),
            lengths.constraints[0],
        )
        assertEquals(Limits(most = 2), lengths.constraints[1].limits)
        assertEquals(LayerSet.of(Layer.BACK_COPPER), places.layers)
        assertEquals(
            setOf(Banned.TRACK, Banned.THROUGH_VIA, Banned.BLIND_VIA, Banned.BURIED_VIA, Banned.MICRO_VIA),
            places.constraints[0].banned,
        )
        assertEquals(3, places.constraints[2].limits.least)
        assertEquals(8500, places.constraints[3].limits.most)
        assertEquals(45, places.constraints[4].limits.least)
        assertEquals("In1.Cu" to "GND", places.constraints[5].run { returnLayer to returnNet })
    }

    @Test
    fun saysWhereFaultsAre() {
        val file =
            read(
                "(version 1)\n(rule a\n  (condition \"A.Widht == 1mm\")\n  (constraint clearance (min 1)))\n(rule b (constraint clearence (min 1mm)))",
            )
        assertEquals(
            listOf(
                RuleFileFault("Could not parse expression 'A.Widht == 1mm'.", 3, 15),
                RuleFileFault("Unrecognized property 'Widht'", 3, 17),
                RuleFileFault("Missing units for '1' (must be mm, in, mil, deg, fs, or ps)", 4, 30),
            ),
            file.faults.take(3),
        )
        assertTrue(file.faults[3].message.startsWith("Unrecognized item 'clearence'. Expected clearance, "))
        assertEquals(listOf(5, 21), file.faults[3].run { listOf(line, column) })
        assertEquals(listOf("a", "b"), file.rules.map { it.name })
        assertTrue(read("(rule a)").faults.single().message == "Missing version statement.")
        fails("(constraint clearance (min \${gap}))", "Unresolved text variable")
        fails("(constraint clearance (min 1mm)) (constraint clearance (min 1mm))", "Rule already has a 'clearance' constraint.")
        fails("(constraint length (min 1mm) (max 5ps))", "Mixed units")
        fails("(constraint clearance (min 5ps))", "Time based units not allowed")
        fails("(layer \"Q.Cu\")", "Unrecognized layer 'Q.Cu'.")
        fails("(constraint clearance (min 1mm)", "Missing ')'.")
        assertEquals(
            "The 'hole' keyword has been deprecated. Please use 'hole_size' instead.",
            rule("(constraint hole (min 1mm))").advice.single().message,
        )
    }

    @Test
    fun refusesSecondItemsWhereThereIsOne() {
        val single = listOf(
            "assertion \"A.Type == 'Graphic'\"", "hole_size (min 0.2mm)", "text_height (min 1mm)", "text_thickness (min 0.1mm)",
            "track_segment_length (min 1mm)", "annular_width (min 0.1mm)", "solder_mask_expansion (opt 0mm)",
            "solder_paste_abs_margin (opt 0mm)",
            "solder_paste_rel_margin (opt 0mm)", "disallow track", "via_diameter (min 0.5mm)", "length (max 100mm)",
            "net_chain_length (max 100mm)", "stub_length (max 1mm)", "return_path (layer 'B.Cu')", "skew (max 1mm)", "via_count (max 2)",
            "via_dangling (max 0)",
            "bridged_mask (min 0)", "microvia_stack_depth (max 2)", "hole_aspect_ratio (max 1)",
        )
        for (constraint in single) {
            for (isFirst in listOf(true, false)) {
                fun text(item: String): String {
                    val parts = listOf("(condition \"$item.Type == 'Graphic'\")", "(constraint $constraint)")
                    return "(version 1)\n(rule test\n" + (if (isFirst) parts else parts.reversed()).joinToString("\n") + "\n)"
                }
                assertEquals(emptyList(), read(text("A")).faults, constraint)
                val fault = read(text("B")).faults.single()
                assertTrue(fault.message.startsWith("Item 'B' is not available"), constraint)
                assertEquals(if (isFirst) 3 else 4, fault.line, constraint)
            }
        }
    }

    @Test
    fun knowsWhichRulesNeedPairs() {
        listOf(
            "(condition \"A.intersectsFrontCourtyard(B.Parent)\")(constraint assertion \"A.Type == 'Graphic'\")",
            "(condition \"AB.isCoupledDiffPair()\")(constraint hole_size (min 0.2mm))",
            "(constraint assertion \"B.Type == 'Graphic'\")",
            "(constraint assertion \"A.intersectsFrontCourtyard(B.Parent.getField('Reference'))\")",
            "(condition \"B.Type == 'Graphic'\")(constraint clearance (min 0.2mm))(constraint hole_size (min 0.2mm))",
            "(condition \"AB.isCoupledDiffPair() && B.Type == 'Track'\")(constraint length (max 100mm))",
        ).forEach { fails(it, "Item 'B' is not available") }
        val coupled = listOf(
            "diff_pair_gap (min 0.2mm)",
            "track_width (min 0.2mm)",
            "diff_pair_uncoupled (max 1mm)",
            "length (max 100mm)",
            "net_chain_length (max 100mm)",
            "skew (max 1mm)",
        ).map { "(condition \"AB.isCoupledDiffPair()\")(constraint $it)" }
        val others = listOf(
            "(condition \"A.Reference == 'B.Width'\")(constraint hole_size (min 0.2mm))",
            "(constraint assertion \"A.Type == 'Graphic'\")",
            "(condition \"A.intersectsFrontCourtyard(B.Parent)\")(constraint physical_clearance (min 100mm))",
            "(condition \"B.Type == 'Track'\")(constraint track_width (min 0.2mm))",
            "(condition \"B.Type == 'Track'\")(constraint track_angle (min 45))",
            "(condition \"B.Type == 'Zone'\")(constraint thermal_relief_gap (min 0.2mm))",
        )
        (coupled + others).forEach(::works)
    }

    @Test
    fun refusesBrokenAssertions() = listOf("A.unknownMethod(1mm)", "A.existsOnLayer('F.Cu','B.Cu')", "A.Track_Width > 0.1mm")
        .forEach { fails("(constraint assertion \"$it\")", "Could not parse expression") }

    @Test
    fun readsRulesForComponentClasses() {
        val file = RuleFile.readComponentRules(
            "(version 1)(assign_component_class power (condition \"A.Reference == 'U*'\"))(assign_component_class all)",
        )
        assertEquals(emptyList(), file.faults)
        assertEquals(listOf("power" to "A.Reference == 'U*'", "all" to null), file.componentRules.map { it.name to it.condition?.text })
    }

    @Test
    fun aStubCanBeLimitedInTime() {
        val stub = works("(constraint stub_length (max 100ps))").constraints.single()
        assertTrue(stub.isTime)
        assertEquals(100_000_000, stub.limits.most)
        assertTrue(!works("(constraint return_path (layer \"B.Cu\"))").constraints.single().isTime)
    }
}
