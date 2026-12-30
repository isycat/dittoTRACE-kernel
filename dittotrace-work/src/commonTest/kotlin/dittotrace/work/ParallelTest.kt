package dittotrace.work

import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@OptIn(ExperimentalAtomicApi::class)
class ParallelTest {
    @Test
    fun givesResultsInOrder() {
        assertEquals(List(1000) { it * it }, mapInParallel(1000) { it * it })
        assertEquals(emptyList(), mapInParallel(0) { it })
    }

    @Test
    fun givesEachThreadItsOwnState() {
        val lists = mapInParallel(500, { ArrayList<Int>() }) { own, i ->
            own.add(i)
            own
        }
        val numbers = lists.distinctBy { list -> list.first() }.flatten().sorted()
        assertEquals(List(500) { it }, numbers)
    }

    @Test
    fun worksWithinWork() {
        val sums = mapInParallel(20) { i -> mapInParallel(50) { it * i }.sum() }
        assertEquals(List(20) { it * 1225 }, sums)
    }

    @Test
    fun helpsWithTheWorkOfOthers() {
        // The second number waits for the first, whose work the other threads can take a part of.
        repeat(50) {
            val sums = mapInParallel<Unit, Int>(2, listOf(intArrayOf(), intArrayOf(0)), {}) { _, i, done ->
                mapInParallel(100) { it }.sum() + if (i == 0) 0 else done(0)
            }
            assertEquals(listOf(4950, 9900), sums)
        }
        assertFailsWith<IllegalStateException> { mapInParallel(3) { i -> mapInParallel(100) { check(i != 1 || it != 37) } } }
    }

    @Test
    fun doesNotWaitForThreadsThatWaitForIt() {
        repeat(200) {
            // Worked out by one team, while another one asks for it on all other threads.
            val sum = lazy { mapInParallel(100) { i -> mapInParallel(10) { it * i }.sum() }.sum() }
            startOnThreads(1) { sum.value }
            assertEquals(List(100) { 222_750 }, mapInParallel(100) { sum.value })
        }
    }

    @Test
    fun waitsForWhatWorkNeeds() {
        val count = 300
        val needs = List(count) { i -> listOf(i * 2 + 1, i * 2 + 2).filter { it < count }.toIntArray() }
        val sums = mapInParallel<Unit, Int>(count, needs, {}) { _, i, done -> i + needs[i].sumOf(done) }
        assertEquals((0 until count).sum(), sums[0])
        val chain = mapInParallel<Unit, Int>(count, List(count) { if (it == 0) intArrayOf() else intArrayOf(it - 1) }, { }) { _, i, done ->
            if (i == 0) 1 else (done(i - 1) + 1)
        }
        assertEquals(count, chain.last())
        assertFailsWith<IllegalStateException> {
            mapInParallel<Unit, Int>(count, needs, {}) { _, i, _ ->
                check(i != count / 2)
                i
            }
        }
    }

    @Test
    fun passesFailuresOn() {
        assertFailsWith<IllegalStateException> { mapInParallel(100) { check(it != 37) } }
        val sign = StopSign { true }
        assertFailsWith<Stopped> { mapInParallel(100) { sign.check() } }
        StopSign.NEVER.check()
    }

    @Test
    fun noDeskIsSharedAndNoMoreThanThereAreAreUsed() {
        // Each notes how many are at it. There are fewer than threads on most machines, and that is what bounds the memory they hold.
        val desks = List(3) { AtomicInt(0) }
        val results = mapInParallel(500, desks) { desk, i ->
            val before = desk.fetchAndAdd(1)
            val inner = mapInParallel(3) { it }.sum()
            desk.fetchAndAdd(-1)
            Triple(i, before, inner)
        }
        assertEquals(List(500) { Triple(it, 0, 3) }, results)
        assertEquals(emptyList(), mapInParallel(0, desks) { _, i -> i })
    }
}
