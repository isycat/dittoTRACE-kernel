package dittotrace.expressions

import kotlin.test.Test
import kotlin.test.assertEquals

/** Ported from KiCad's test_text_eval_parser_integration.cpp. */
class ExpressionsInTextTest {
    @Test
    fun realWorldScenarios() = check(
        $$"""
            Board area: @{${board_width} * ${board_height}} mm² => Board area: 8000 mm²
            Perimeter: @{2 * (${board_width} + ${board_height})} mm => Perimeter: 360 mm
            Diagonal: @{format(sqrt(pow(${board_width}, 2) + pow(${board_height}, 2)), 1)} mm => Diagonal: 128.1 mm
            Project: ${project_name} | Designer: ${designer} | Rev: @{${revision}}
                => Project: My PCB Project | Designer: John Doe | Rev: 3
            Parts @{${component_count}} | Density: @{format(${component_count} / (${board_width} * ${board_height} / 10000), 2)} per cm²
                => Parts 45 | Density: 56.25 per cm²
            Status: @{if(${component_count} > 50, "Complex", "Simple")} design => Status: Simple design
            Status: @{if(${trace_width} >= 0.2, "Standard", "Fine pitch")} (@{${trace_width}}mm) => Status: Standard (0.2mm)
            PCB Summary:⏎- Size: @{${board_width}}×@{${board_height}}mm⏎- Area: @{${board_width} * ${board_height}}mm²⏎- Components: @{${component_count}}
                => PCB Summary:⏎- Size: 100×80mm⏎- Area: 8000mm²⏎- Components: 45
            Invalid: @{${undefined_var}} test => error
            """,
        "board_width" to Value.Number(100.0),
        "board_height" to Value.Number(80.0),
        "trace_width" to Value.Number(0.2),
        "component_count" to Value.Number(45.0),
        "revision" to Value.Number(3.0),
        "project_name" to Value.Text("My PCB Project"),
        "designer" to Value.Text("John Doe"),
    )

    @Test
    fun parsingEdgeCases() = check(
        $$"""
            @{ 2 + 3 } => 5
            @{⇥2⇥+⇥3⇥} => 5
            @{⏎2⏎+⏎3⏎} => 5
            @{"Hello\"World\""} => Hello"World"
            @{"Line1\nLine2"} => Line1⏎Line2
            A: @{1+1}, B: @{2*2}, C: @{3^2} => A: 2, B: 4, C: 9
            @{((((2))))} => 2
            @{(2 + 3) * (4 + 5)} => 45
            No calculations here => No calculations here
            @{0} => 0
            @{-0} => 0
            @{0.1 + 0.2} ~> 0.3
            @{1.0 / 3.0} ~> 0.333333
            @{1000000 * 1000000} ~> 1e+12
            """,
    )

    @Test
    fun callbackVariableResolution() = check(
        $$"""
            @{${dynamic_value}} => 42
            Message: ${dynamic_string} => Message: Hello from callback
            @{format(${computed_value}, 1)} => 70.7
            @{${dynamic_value} + ${computed_value}} ~> 112.7
            ${nonexistent} => error
            """,
        "dynamic_value" to Value.Number(42.0),
        "dynamic_string" to Value.Text("Hello from callback"),
        "computed_value" to Value.Number(70.71063121),
    )

    @Test
    fun errorsLeaveTheRestOfTheText() {
        val result = Evaluator(FixedSurroundings()).evaluate("Good @{2+2} bad @{2+} good @{3+3}")
        assertEquals("Good 4 bad @{2+} good 6", result.text)
        assertEquals(1, result.errors.size)
    }

    @Test
    fun environmentFrameCapturesDynamicSources() = check(
        $$"""
            @{format(now(), 0)} => 1728000000
            @{format(today(), 0)} => 20000
            """,
    )
}
