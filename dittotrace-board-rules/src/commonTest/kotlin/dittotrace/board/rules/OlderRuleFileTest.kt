package dittotrace.board.rules

import dittotrace.testkit.kicadText
import kotlin.test.Test
import kotlin.test.assertEquals

class OlderRuleFileTest {
    @Test
    fun ruleFilesAreAsKicadWritesThem() {
        val older = ruleFileForKicad10(kicadText("qa/data/downgrade/golden/current/rules.kicad_dru"))
        assertEquals(kicadText("qa/data/downgrade/golden/v10/rules.kicad_dru"), older.text)
        assertEquals(listOf("chain"), older.dropped)
    }

    private fun dropped(rule: String) = ruleFileForKicad10("(version 1)\n(rule a $rule)").dropped.isNotEmpty()

    @Test
    fun onlyRulesWithNewWordsAreDropped() {
        assertEquals(false, dropped("(condition \"A.inDiffPair('x') && A.Hole_Size_X > 0.5mm\") (constraint skew (max 1mm))"))
        assertEquals(false, dropped("(layer \"stub_length\") (constraint disallow track via) (severity error)"))
        assertEquals(true, dropped("(constraint disallow track stacked_via)"))
        assertEquals(true, dropped("(condition \"A.inNetChain('x')\") (constraint skew (max 1mm))"))
        assertEquals(true, dropped("(condition \"A.Parent.Reference == 'R1'\") (constraint clearance (min 1mm))"))
        assertEquals(true, dropped("(constraint hole_aspect_ratio (max 8))"))
    }

    @Test
    fun widthsOfLinesHaveTheirOldName() {
        val rule = "(version 1)\n(rule a (constraint line_width (min 0.1mm)))\n"
        assertEquals(rule.replace("line_width", "text_thickness"), ruleFileForKicad10(rule).text)
    }
}
