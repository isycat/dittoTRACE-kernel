package dittotrace.work

import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalAtomicApi::class)
class RoomTest {
    @Test
    fun noMoreIsTakenThanThereIs() {
        val room = Room(MOST)
        val taken = AtomicInt(0)
        val results = mapInParallel(200) { i ->
            val need = i % 7 + 1
            room.with(need.toLong()) {
                val now = (taken.fetchAndAdd(need) + need)
                // Work within it goes on other threads too, which may be waiting for room themselves.
                val inner = mapInParallel(20) { it }.sum()
                taken.fetchAndAdd(-need)
                now to inner
            }
        }
        assertTrue(results.all { (now, inner) -> now <= MOST && inner == 190 })
        assertEquals(0, taken.load())
    }

    @Test
    fun whatNeedsMoreThanThereIsGoesOnAlone() {
        val room = Room(MOST)
        val isAlone = AtomicInt(0)
        val results = mapInParallel(20) {
            room.with(MOST * 3) {
                val now = (isAlone.fetchAndAdd(1) + 1)
                isAlone.fetchAndAdd(-1)
                now
            }
        }
        assertEquals(List(20) { 1 }, results)
    }

    @Test
    fun whatFailsGivesItsRoomBack() {
        val room = Room(MOST)
        repeat(3) { assertFailsWith<IllegalStateException> { room.with(MOST) { error("no") } } }
        assertEquals(1, room.with(MOST) { 1 })
    }

    private companion object {
        const val MOST = 10L
    }
}
