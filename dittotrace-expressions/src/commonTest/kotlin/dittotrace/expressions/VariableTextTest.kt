package dittotrace.expressions

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Ported from KiCad's test_expand_text_vars.cpp. */
class VariableTextTest {
    private val values = mapOf("VAR" to "value", "X" to "5", "Y" to "2", "ROW" to "3", "OUTER" to $$"<${X}>", "LOOP" to $$"${LOOP}")
    private val variables = VariableText(Evaluator(FixedSurroundings()), values::get)

    private fun expand(text: String, use: TextUse = TextUse.SHOWN) =
        variables.expanded(text, use).replace(VariableText.KEPT_VARIABLE, '§').replace(VariableText.KEPT_EXPRESSION, '¤')

    @Test
    fun generatedFieldNames() {
        for (name in listOf($$"${NET_NAME(1)}", $$"${PIN_NAME(A1)}", $$"${PROPERTY.Position_X}", $$"@{${X}+${Y}}")) {
            assertTrue(VariableText.isGeneratedField(name), name)
        }
        for (name in listOf($$"Net ${NET_NAME(1)}", $$"${NET_NAME(1)}${NET_NAME(2)}", $$"${NET_NAME(1}")) {
            assertFalse(VariableText.isGeneratedField(name), name)
        }
    }

    @Test
    fun assertionsRemainAvailableOnlyDuringRuleChecks() {
        for (mark in listOf("ERC_WARNING", "ERC_ERROR", "DRC_WARNING", "DRC_ERROR")) {
            val assertion = $$"${$$mark Check this item}"
            assertEquals(assertion, expand(assertion, TextUse.CHECKED))
            assertEquals("", expand(assertion))
        }
    }

    @Test
    fun simpleVariable() = assertEquals("value", expand($$"${VAR}"))

    @Test
    fun multipleVariables() = assertEquals("5+2", expand($$"${X}+${Y}"))

    @Test
    fun escapedVariable() = assertEquals("§VAR}", expand($$"\\${VAR}"))

    @Test
    fun escapedThenRegularVariable() = assertEquals("§literal}value", expand($$"\\${literal}${VAR}"))

    @Test
    fun regularThenEscapedVariable() = assertEquals("value§literal}", expand($$"${VAR}\\${literal}"))

    @Test
    fun escapedInsideMathExpression() = assertEquals("@{§X}+2}", expand($$"@{\\${X}+${Y}}"))

    @Test
    fun escapedInsideVariableReference() = assertEquals($$"${prefix§suffix}}", expand($$"${prefix\\${suffix}}"))

    @Test
    fun multipleEscapedInMathExpression() = assertEquals("@{§A}+§B}+2}", expand($$"@{\\${A}+\\${B}+${Y}}"))

    @Test
    fun escapedAtInExpression() = assertEquals("value¤literal}", expand($$"${VAR}\\@{literal}"))

    @Test
    fun consecutiveEscaped() = assertEquals("§A}§B}", expand($$"\\${A}\\${B}"))

    @Test
    fun backslashBeforeVariableIsEscape() = assertEquals("subdir§VAR}_file.txt", expand($$"subdir\\${VAR}_file.txt"))

    @Test
    fun forwardSlashBeforeVariableExpands() = assertEquals("subdir/value_file.txt", expand($$"subdir/${VAR}_file.txt"))

    @Test
    fun quotedBraceDoesNotEndMathExpression() {
        val unchanged = """
            @{"{"}
            @{"}"}
            @{'{'}
            Prefix @{"{"} suffix
            @{"\\"} @{"{"}
            @{upper("x{y")}
            @{1"}
            @{2" + 1mm}
            @{2"} and @{3mm}
            @{"abc}
        """
        for (text in unchanged.trimIndent().lines()) assertEquals(text, expand(text))
        assertEquals("@{concat(\"{\", 5)}", expand($$"@{concat(\"{\", ${X})}"))
    }

    @Test
    fun backslashSeparatorBeforeVarExpands() =
        assertEquals("Output\\BoM/value_file.csv", expand(VariableText.pathWithVariables($$"Output\\BoM\\${VAR}_file.csv")))

    @Test
    fun multipleVarsAfterBackslashSeparators() =
        assertEquals("Output\\BoM/5_V2.csv", expand(VariableText.pathWithVariables($$"Output\\BoM\\${X}_V${Y}.csv")))

    @Test
    fun forwardSlashPathUnchanged() =
        assertEquals("Output/BoM/value.csv", expand(VariableText.pathWithVariables($$"Output/BoM/${VAR}.csv")))

    @Test
    fun nonVariableBackslashesArePreserved() =
        assertEquals("Output\\BoM\\literal.csv", VariableText.pathWithVariables("Output\\BoM\\literal.csv"))

    @Test
    fun addressesHaveNoEscapes() {
        assertEquals("File:\\\\value\\part.pdf", expand($$"File:\\\\${VAR}\\part.pdf", TextUse.ADDRESS))
        assertEquals("File://value/part.pdf", expand($$"File://${VAR}/part.pdf", TextUse.ADDRESS))
    }

    @Test
    fun resolvesVariablesThenExpressions() {
        assertEquals("Net_7", variables.resolved($$"Net_@{${ROW}*2+1}"))
        assertEquals("3:9", variables.resolved($$"${ROW}:@{${ROW}*${ROW}}"))
        assertEquals("2_4_6", variables.resolved("@{1+1}_@{2+2}_@{3+3}"))
        assertEquals("plain", variables.resolved("plain"))
        assertEquals("<5>", variables.resolved($$"${OUTER}"))
        assertEquals($$"${unknown}", variables.resolved($$"${unknown}"))
        assertEquals($$"${LOOP}", variables.resolved($$"${LOOP}"))
    }

    @Test
    fun marksGoBackToWhatWasWritten() {
        val resolved = variables.resolved($$"\\${VAR} \\@{1+1} ${VAR}")
        assertEquals($$"${VAR} @{1+1} value", VariableText.withoutMarks(resolved))
        assertEquals($$"\\${VAR} \\@{1+1} value", VariableText.withoutMarks(resolved, withBackslash = true))
    }
}
