package dittotrace.board.checks

import dittotrace.board.rules.BoardCheck
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** What texts of KiCad's boards say themselves, and texts that read the wrong way round. */
class TextFaultsTest {
    @Test
    fun textsTellOfFaults() {
        val report = kicadBook("issue24442").report()
        val errors = report.of(BoardCheck.GENERIC_ERROR).joinToString { it.text }
        val warnings = report.of(BoardCheck.GENERIC_WARNING).joinToString { it.text }
        assertEquals(3, report.of(BoardCheck.GENERIC_ERROR).size)
        assertEquals(2, report.of(BoardCheck.GENERIC_WARNING).size)
        assertEquals(0, report.of(BoardCheck.UNRESOLVED_VARIABLE).size)
        for (text in listOf("start_of_text", "placeholder_text", "text_box_error")) assertContains(errors, text)
        for (text in listOf("this_is_warning", "embedded_warning")) assertContains(warnings, text)
        assertFalse("not_a_real_error" in errors)
    }

    @Test
    fun textsReadTheRightWayFromTheirSide() {
        val checks = arrayOf(BoardCheck.MIRRORED_TEXT_ON_FRONT_LAYER, BoardCheck.UNMIRRORED_TEXT_ON_BACK_LAYER)
        assertEquals(8, kicadBook("incorrect_text_mirroring_drc").filled().faults(*checks).size)
    }
}
