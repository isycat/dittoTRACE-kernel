package dittotrace.geometry

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

/** Trees that share what they have in common take the place of KiCad's dynamic trees and of its trees that copy on write. */
class BoxTreeTest {
    private val empty = BoxTree.of(emptyList())

    private fun BoxTree.search(box: Box): List<Int> = buildList { this@search.forEach(box) { add(it) } }
    private fun BoxTree.everything(): Set<Int> = buildSet { this@everything.forEach { add(it) } }

    private fun boxAt(x: Int, y: Int, size: Int) = Box(x, y, x + size, y + size)

    private fun treeOf(count: Int, boxOf: (Int) -> Box): BoxTree = (0 until count).fold(empty) { tree, i -> tree.with(i, boxOf(i)) }

    private fun randomBox(random: Random, most: Int, size: Int): Box {
        val x = random.nextInt(-most, most)
        val y = random.nextInt(-most, most)
        return Box(x, y, x + random.nextInt(1, size), y + random.nextInt(1, size))
    }

    private fun assertFindsAll(tree: BoxTree, boxes: Map<Int, Box>, query: Box) {
        val found = tree.search(query)
        assertEquals(found.size, found.toSet().size)
        assertEquals(boxes.filterValues { it.intersects(query) }.keys, found.toSet())
    }

    @Test
    fun theOnlyThingUnderANodeCanBeTakenOut() {
        // Built at once, the last of so many is alone in its leaf, and that in the node over it.
        for (count in listOf(1, 17, 257, 4097)) {
            val boxes = List(count) { Box(it * 10, 0, it * 10 + 5, 5) }
            for (id in setOf(0, count - 1)) {
                val left = ArrayList<Int>()
                BoxTree.of(boxes).without(id, boxes[id]).forEach(left::add)
                assertEquals((0 until count) - id, left.sorted())
            }
            val none = boxes.indices.fold(BoxTree.of(boxes)) { tree, id -> tree.without(id, boxes[id]) }
            assertEquals(0, none.size)
        }
    }

    @Test
    fun emptyTree() {
        assertEquals(0, empty.size)
        assertEquals(emptyList(), empty.search(Box(0, 0, 100, 100)))
        assertEquals(emptySet(), empty.everything())
    }

    @Test
    fun singleInsert() {
        val tree = empty.with(42, Box(10, 20, 30, 40))
        assertEquals(1, tree.size)
        assertEquals(listOf(42), tree.search(Box(0, 0, 15, 25)))
        assertEquals(emptyList(), tree.search(Box(100, 100, 200, 200)))
    }

    @Test
    fun bulkInsert1K() {
        val tree = treeOf(1000) { boxAt(it * 10, it * 10, 9) }
        assertEquals(1000, tree.size)
        assertEquals(listOf(500), tree.search(boxAt(5000, 5000, 9)))
    }

    @Test
    fun removeExisting() {
        val tree = empty.with(1, boxAt(0, 0, 10)).with(2, boxAt(20, 20, 10)).without(1, boxAt(0, 0, 10))
        assertEquals(1, tree.size)
        assertEquals(listOf(2), tree.search(Box(-100, -100, 100, 100)))
    }

    @Test
    fun removeNonExistent() {
        assertEquals(1, empty.with(1, boxAt(0, 0, 10)).without(999, boxAt(100, 100, 100)).size)
    }

    @Test
    fun searchOverlapDisjointAll() {
        val tree = treeOf(4) { boxAt(it % 2 * 100, it / 2 * 100, 10) }
        assertEquals(setOf(0, 2), tree.search(Box(-10, -10, 50, 200)).toSet())
        assertEquals(emptyList(), tree.search(Box(50, 50, 90, 90)))
        assertEquals(4, tree.search(Box(-1000, -1000, 1000, 1000)).size)
    }

    @Test
    fun bulkInsertAndBruteForce() {
        val random = Random(67890)
        val boxes = (0 until 5000).associateWith { randomBox(random, 500000, 5000) }
        val tree = treeOf(5000, boxes::getValue)
        assertEquals(5000, tree.size)
        repeat(50) { assertFindsAll(tree, boxes, randomBox(random, 500000, 50000)) }
    }

    @Test
    fun removeAndVerify() {
        val boxOf = { i: Int -> boxAt(i * 5, i * 5, 4) }
        val tree = (0 until 200 step 2).fold(treeOf(200, boxOf)) { tree, i -> tree.without(i, boxOf(i)) }
        assertEquals(100, tree.size)
        assertEquals((1 until 200 step 2).toSet(), tree.search(Box(-10000, -10000, 10000, 10000)).toSet())
    }

    @Test
    fun nearestNeighbors() {
        assertEquals(listOf(0, 1, 2), treeOf(20) { boxAt(it * 100, 0, 10) }.nearest(Point(0, 0), 3))
    }

    @Test
    fun iteratorFullCoverage() {
        assertEquals((0 until 200).toSet(), treeOf(200) { Box(it * 3, it * 7, it * 3 + 2, it * 7 + 6) }.everything())
    }

    @Test
    fun earlyTermination() {
        var count = 0
        assertFalse(treeOf(100) { boxAt(0, 0, 100) }.all(boxAt(0, 0, 100)) { ++count < 5 })
        assertEquals(5, count)
    }

    @Test
    fun removeMovedItem() {
        val tree = empty.with(42, boxAt(100, 100, 100)).with(99, boxAt(500, 500, 100)).without(42, boxAt(300, 300, 100))
        assertEquals(1, tree.size)
        assertEquals(listOf(99), tree.search(Box(-1000, -1000, 1000, 1000)))
    }

    @Test
    fun stressInterleavedInsertRemoveQuery() {
        val random = Random(11111)
        val boxes = mutableMapOf<Int, Box>()
        var tree = empty
        repeat(1000) { id ->
            val choice = random.nextInt(10)
            if (choice < 5 || boxes.isEmpty()) {
                val box = randomBox(random, 50000, 5000)
                boxes[id] = box
                tree = tree.with(id, box)
            } else if (choice < 7) {
                val (old, box) = boxes.entries.random(random)
                tree = tree.without(old, box)
                boxes.remove(old)
            } else {
                assertFindsAll(tree, boxes, randomBox(random, 50000, 25000))
            }
        }
        assertEquals(boxes.size, tree.size)
    }

    @Test
    fun bulkLoadEmpty() = assertEquals(emptySet(), BoxTree.of(emptyList()).everything())

    @Test
    fun bulkLoadSingleItem() {
        val tree = BoxTree.of(listOf(Box(10, 20, 30, 40)), intArrayOf(42))
        assertEquals(1, tree.size)
        assertEquals(listOf(42), tree.search(Box(0, 0, 100, 100)))
    }

    @Test
    fun bulkLoadCorrectnessVsBruteForce() {
        val random = Random(99999)
        val boxes = List(5000) { randomBox(random, 50000, 5000) }
        val tree = BoxTree.of(boxes)
        assertEquals(5000, tree.size)
        val byId = boxes.withIndex().associate { it.index to it.value }
        repeat(200) { assertFindsAll(tree, byId, randomBox(random, 50000, 25000)) }
        assertEquals(byId.keys, tree.everything())
    }

    @Test
    fun bulkLoadThenInsertAndRemove() {
        val random = Random(77777)
        val boxes = (0 until 600).associateWithTo(mutableMapOf()) { randomBox(random, 50000, 5000) }
        var tree = BoxTree.of(List(500, boxes::getValue))
        for (i in 500 until 600) tree = tree.with(i, boxes.getValue(i))
        assertEquals(600, tree.size)
        repeat(50) {
            val (id, box) = boxes.entries.random(random)
            tree = tree.without(id, box)
            boxes.remove(id)
        }
        assertEquals(boxes.size, tree.size)
        assertFindsAll(tree, boxes, Box(-200000, -200000, 200000, 200000))
    }

    private fun row(count: Int) = treeOf(count) { boxAt(it * 10, 0, 9) }

    @Test
    fun cloneMutateInsert() {
        val tree = row(50)
        val changed = tree.with(999, boxAt(1000, 1000, 10))
        assertEquals(50, tree.size)
        assertEquals(51, changed.size)
        assertEquals(emptyList(), tree.search(boxAt(1000, 1000, 10)))
        assertEquals(listOf(999), changed.search(boxAt(1000, 1000, 10)))
    }

    @Test
    fun cloneMutateRemove() {
        val tree = row(50)
        val changed = tree.without(0, boxAt(0, 0, 9))
        assertNotSame(tree, changed)
        assertEquals(50, tree.size)
        assertEquals(49, changed.size)
        assertTrue(0 in tree.search(boxAt(0, 0, 9)))
    }

    @Test
    fun multiLevelClone() {
        val first = row(30)
        val second = first.with(100, boxAt(500, 500, 10))
        val third = second.with(200, boxAt(600, 600, 10))
        assertEquals(listOf(30, 31, 32), listOf(first.size, second.size, third.size))
        assertEquals(emptyList(), first.search(boxAt(500, 500, 110)))
        assertEquals(listOf(100), second.search(boxAt(500, 500, 110)))
    }

    @Test
    fun insertAfterBulkLoadStaysBalancedAndReachable() {
        var tree = BoxTree.of(List(4096) { boxAt(it % 64 * 100, it / 64 * 100, 50) })
        for (i in 0 until 1000) {
            val box = boxAt(-100 - i * 100, 0, 50)
            tree = tree.with(4096 + i, box)
            assertEquals(listOf(4096 + i), tree.search(box).filter { it == 4096 + i })
        }
        assertTrue(tree.height <= 5)
    }

    @Test
    fun removeFindsItemOutsideGivenBox() {
        val tree = treeOf(100) { boxAt(it * 10, 0, 5) }
        val changed = tree.without(42, boxAt(5000, 5000, 5))
        assertEquals(99, changed.size)
        assertFalse(42 in changed.everything())
        assertTrue(42 in tree.everything())
    }
}
