package dittotrace.expressions

import kotlin.test.Test

/** Ported from KiCad's test_text_eval_numeric_compat.cpp. */
class UnitExpressionTest {
    @Test
    fun validResults() = check(
        $$"""
            @{} => error
            @{1} => 1
            @{1.5} => 1.5
            @{1+2} => 3
            @{1 + 2} => 3
            @{1.5 + 0.2 + 0.1} => 1.8
            @{3 - 10} => -7
            @{1 + 2 + 10 + 1000.05} => 1013.05
            @{1 + 2 - 4 * 20 / 2} => -37
            @{(1)} => 1
            @{-(1 + (2 - 4)) * 20.8 / 2} => 10.4
            @{+2 - 1} => 1
            """,
    )

    @Test
    fun invalidResults() = check(
        $$"""
            @{1+} => error
            @{*2 + 1} => error
            @{1 / 0} => error
            @{1 + ${unknown}} => error
            @{(1 + 2} => error
            @{1 + 2)} => error
            @{1 $ 2} => error
            """,
    )

    @Test
    fun variableExpressions() = check(
        $$"""
            @{${x}} => 10
            @{${y}} => 5
            @{${x} + ${y}} => 15
            @{${x} * ${y}} => 50
            @{${x} - ${y}} => 5
            @{${x} / ${y}} => 2
            @{(${x} + ${y}) * 2} => 30
            @{${undefined}} => error
            @{${x} + ${undefined}} => error
            """,
        "x" to Value.Number(10.0),
        "y" to Value.Number(5.0),
    )

    @Test
    fun mathFunctions() = check(
        $$"""
            @{abs(-5)} => 5
            @{min(3, 7)} => 3
            @{max(3, 7)} => 7
            @{sqrt(16)} => 4
            @{ceil(3.2)} => 4
            @{floor(3.8)} => 3
            @{round(3.6)} => 4
            @{pow(2, 3)} => 8
            @{sum(1, 2, 3)} => 6
            @{avg(2, 4, 6)} => 4
            """,
    )

    @Test
    fun setVar() {
        check("@{1 + $" + "{MoL}} => 43", "MoL" to Value.Number(42.0))
        check("@{1 + $" + "{MoL} + $" + "{piish}} => 426.1", "MoL" to Value.Number(422.0), "piish" to Value.Number(3.1))
    }

    @Test
    fun unitInfrastructureReadiness() {
        check("@{5 * 2} => 10")
        check("@{3.5 + 1.5} => 5", unit = MeasureUnit.INCH)
        check("@{100 / 4} => 25", unit = MeasureUnit.MIL)
        check("@{(10 + 5) * 2 - 1} => 29", unit = MeasureUnit.CENTIMETER)
        check("@{$" + "{length} * 2} => 50.8", "length" to Value.Number(25.4), unit = MeasureUnit.MICROMETER)
    }

    @Test
    fun unitMixingExpectations() = check(
        $$"""
            @{25.4 + 12.7} ~> 38.1
            @{1mm} => 1
            @{1in} => 25.4
            @{1000mil} => 25.4
            @{1mm + 1in} => 26.4
            @{1in + 1000mil} => 50.8
            @{10mm + 0.5in + 500mil} => 35.4
            @{1 mm} => 1
            @{1 in} => 25.4
            @{${width}mm + 1in} => 35.4
            @{${width} * 1mm + 1in} => 35.4
            @{25.4 + 0.0254} => 25.4254
            @{1.0 + 25.4} => 26.4
            @{25.4 + 25.4} => 50.8
            """,
        "width" to Value.Number(10.0),
    )

    @Test
    fun actualUnitParsing() {
        check(
            $$"""
            @{1mil} => 0.0254
            @{1cm} => 10
            @{1000um} => 1
            @{1"} => 25.4
            @{(1in + 500mil) * 2} ~> 76.2
            """,
        )
        check(
            $$"""
            @{1in} => 1
            @{25.4mm} => 1
            @{1in + 1000mil} => 2
            """,
            unit = MeasureUnit.INCH,
        )
    }

    @Test
    fun unitParsingEdgeCases() = check(
        $$"""
            @{25.4} => 25.4
            @{0mm} => 0
            @{0in} => 0
            @{2.54cm} => 25.4
            @{0.5in} => 12.7
            @{1um} => 0.001
            """,
    )

    @Test
    fun unitParsingPriority() = check(
        $$"""
            @{40mil} ~> 1.016
            @{10mm} ~> 10
            @{1000um} ~> 1
            @{1mm + 40mil} ~> 2.016
            @{1k} ~> 1000
            @{40m} ~> 0.04
            @{100thou} ~> 2.54
            """,
    )

    @Test
    fun rkmComponentValues() = check(
        $$"""
            @{330R/2} => 165
            @{3k3/2} => 1650
            @{3M3} => 3300000
            @{4F7} => 4.7
            @{3E3} => 3000
            @{1E+sqrt(4)} ~> 1e18
            @{1Rin} => error
            """,
    )
}
