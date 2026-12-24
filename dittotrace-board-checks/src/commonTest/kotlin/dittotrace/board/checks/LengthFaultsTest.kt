package dittotrace.board.checks

import dittotrace.board.rules.BoardCheck
import dittotrace.files.with
import dittotrace.model.Severity
import kotlin.test.Test
import kotlin.test.assertEquals

/** Lengths, delays and skews on boards of KiCad. */
class LengthFaultsTest {
    @Test
    fun netsOfTheRightLengthHaveNoFaults() {
        for (path in listOf("length_calculations", "time_calculations", "issue22536", "via_off_center")) {
            assertEquals(emptyList(), kicadBook(path).filled().faults(BoardCheck.LENGTH).map { it.text }, path)
        }
    }

    @Test
    fun aDelayOfAPairIsNotTakenForTheWholeNet() {
        val faults = kicadBook("issue23868/issue23868").faults(BoardCheck.LENGTH)
        assertEquals(0, faults.count { it.rule?.name == "diff_propagation_delay" })
    }

    @Test
    fun aClassWithoutItsTuningProfileIsReported() {
        val book = kicadBook("drc_missing_tuning_profile").filled().with(mapOf(BoardCheck.MISSING_TUNING_PROFILE to Severity.ERROR))
        val ignored = listOf(BoardCheck.DANGLING_VIA, BoardCheck.NOT_IN_LIBRARY, BoardCheck.DIFFERS_FROM_LIBRARY)
        assertEquals(2, book.report().violations.count { it.severity == Severity.ERROR && it.check !in ignored })
    }

    @Test
    fun netsOfAChainHaveOneTuningProfile() {
        val path = "drc_net_chain_tuning_profiles/test_drc_net_chain_tuning_profiles"
        assertEquals(1, kicadBook(path).filled().faults(BoardCheck.NET_CHAIN_TUNING_PROFILES).size)
    }

    @Test
    fun skewIsMeasuredInPairsAndInGroups() {
        assertEquals(2, kicadBook("skew_within_diff_pairs_drc").filled().faults(BoardCheck.SKEW).size)
        assertEquals(5, kicadBook("skew_group_matched_drc").filled().faults(BoardCheck.SKEW).size)
    }

    @Test
    fun theLeastSkewIsNotAskedOfTheNetThatOthersAreMeasuredBy() {
        fun count(least: Double): Int {
            val rule = "(rule \"skew\" (constraint skew (min ${least}mm) (max 0.55mm) (within_diff_pairs)) " +
                "(condition \"A.inDiffPair('*')\"))"
            return KicadCase("diff_pair_uncoupled_tuning_drc").book(rules = "(version 1) $rule").faults(BoardCheck.SKEW).size
        }
        assertEquals(0, count(0.05))
        assertEquals(1, count(0.45))
    }
}
