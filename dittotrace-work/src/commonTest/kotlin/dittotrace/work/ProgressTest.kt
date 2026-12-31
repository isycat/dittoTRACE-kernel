package dittotrace.work

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProgressTest {
    private val heard = ArrayList<Double>()
    private val progress = Progress { heard += it }

    @Test
    fun stagesCountByTheirWeights() {
        val stages = Stages(progress, listOf(1, 3))
        stages.begin(0, 2)
        repeat(2) { stages.step() }
        stages.begin(1, 3)
        repeat(3) { stages.step() }
        stages.end()
        assertEquals(listOf(0.0, 0.125, 0.25, 0.25, 0.5, 0.75, 1.0, 1.0), heard)
    }

    @Test
    fun aStageCanHaveStagesOfItsOwn() {
        val inner = Stages(Stages(progress, listOf(1, 1)).part(1), listOf(1, 1))
        inner.begin(1)
        inner.end()
        assertEquals(listOf(0.75, 1.0), heard)
    }

    @Test
    fun manySmallStepsAreNotAllReported() {
        val stages = Stages(progress, listOf(1))
        stages.begin(0, 1_000_000)
        repeat(1_000_000) { stages.step() }
        assertEquals(heard.sorted(), heard)
        assertTrue(heard.size in 100..300)
        assertEquals(1.0, heard.last())
    }
}
