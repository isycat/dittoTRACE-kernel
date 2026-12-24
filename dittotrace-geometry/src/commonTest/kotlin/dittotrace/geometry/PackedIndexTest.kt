package dittotrace.geometry

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PackedIndexTest {
    private fun BoxIndex.search(box: Box): List<Int> = buildList { this@search.forEach(box) { add(it) } }

    private fun boxAt(x: Int, y: Int, size: Int) = Box(x, y, x + size, y + size)

    @Test
    fun emptyTree() {
        val index = BoxIndex.of(emptyList())
        assertEquals(0, index.size)
        assertEquals(emptyList(), index.search(Box(0, 0, 100, 100)))
    }

    @Test
    fun singleItem() {
        val index = BoxIndex.of(listOf(Box(10, 20, 30, 40)))
        assertEquals(1, index.size)
        assertEquals(listOf(0), index.search(Box(0, 0, 15, 25)))
        assertEquals(emptyList(), index.search(Box(100, 100, 200, 200)))
    }

    @Test
    fun knownGrid() {
        val index = BoxIndex.of(List(100) { boxAt(it % 10 * 10, it / 10 * 10, 10) })
        assertEquals(setOf(0, 1, 10, 11), index.search(Box(0, 0, 19, 19)).toSet())
        assertEquals((0 until 100).toSet(), index.search(Box(0, 0, 100, 100)).toSet())
    }

    @Test
    fun pointItems() = assertEquals(listOf(10), BoxIndex.of(List(50) { boxAt(it * 10, it * 10, 0) }).search(boxAt(100, 100, 0)))

    @Test
    fun overlappingItems() = assertEquals(20, BoxIndex.of(List(20) { Box(-it, -it, it + 10, it + 10) }).search(boxAt(0, 0, 0)).size)

    @Test
    fun earlyTermination() {
        var count = 0
        assertFalse(BoxIndex.of(List(100) { boxAt(0, 0, 100) }).all(boxAt(0, 0, 100)) { ++count < 3 })
        assertEquals(3, count)
    }

    @Test
    fun fullIteration() = assertEquals(
        (0 until 100).toSet(),
        BoxIndex.of(List(100) { boxAt(it, it, 1) }).search(boxAt(0, 0, 101)).toSet(),
    )

    @Test
    fun largeDatasetBruteForce() {
        val random = Random(12345)
        fun randomBox(size: Int): Box {
            val x = random.nextInt(-1000000, 1000000)
            val y = random.nextInt(-1000000, 1000000)
            return Box(x, y, x + random.nextInt(1, size), y + random.nextInt(1, size))
        }
        val boxes = List(10000) { randomBox(10000) }
        val index = BoxIndex.of(boxes)
        repeat(100) {
            val query = randomBox(100000)
            val found = index.search(query)
            assertEquals(found.size, found.toSet().size)
            assertEquals(boxes.indices.filter { boxes[it].intersects(query) }.toSet(), found.toSet())
        }
    }
}
