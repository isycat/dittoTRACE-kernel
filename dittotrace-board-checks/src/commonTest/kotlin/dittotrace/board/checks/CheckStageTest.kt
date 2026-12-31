package dittotrace.board.checks

import kotlin.test.Test
import kotlin.test.assertEquals

class CheckStageTest {
    @Test
    fun theStagesFollowTheProgress() {
        val seen = (0..100).map { BoardReport.stageAt(it / 100.0) }
        assertEquals(CheckStage.entries.toList(), seen.distinct())
        assertEquals(CheckStage.CONNECTIONS, seen.first())
        assertEquals(CheckStage.BOARD, seen.last())
    }
}
