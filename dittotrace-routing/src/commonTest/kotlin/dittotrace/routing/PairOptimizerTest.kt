package dittotrace.routing

import dittotrace.geometry.first
import dittotrace.geometry.last
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PairOptimizerTest {
    /** Two tracks 450 µm apart that go up before they go aside. */
    private fun detour(): DiffPair {
        val near = line(
            1, 0, 0, 2_000_000, 0, 4_000_000, 2_000_000, 4_000_000, 5_000_000, 10_000_000, 5_000_000, 10_000_000, 30_000_000,
            width = 200_000,
        )
        val far = line(
            2, 0, 450_000, 1_813_604, 450_000, 3_550_000, 2_186_396, 3_550_000, 5_450_000, 9_550_000, 5_450_000, 9_550_000, 30_000_000,
            width = 200_000,
        )
        return DiffPair(near, far, PairForm(200_000, 250_000))
    }

    @Test
    fun aDetourOfBothTracksIsTakenOut() {
        val pair = detour()
        val before = pair.positive.length + pair.negative.length
        val world = worldOf(PairRules())
        PairOptimizer(world).optimize(pair)
        assertTrue(pair.positive.length + pair.negative.length < before)
        assertEquals(detour().positive.first(), pair.positive.first())
        assertEquals(detour().positive.last(), pair.positive.last())
        assertEquals(detour().negative.last(), pair.negative.last())
        world.add(pair.positiveLine.loose())
        assertNull(world.firstObstacle(pair.negativeLine))
    }

    @Test
    fun aDetourAroundSomethingStays() {
        val pair = detour()
        val wall = pad(6_500_000, 2_500_000, 5, radius = 1_500_000)
        val world = worldOf(PairRules(), wall)
        PairOptimizer(world).optimize(pair)
        assertNull(world.firstObstacle(pair.positiveLine))
        assertNull(world.firstObstacle(pair.negativeLine))
    }
}
