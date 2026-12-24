package dittotrace.geometry

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class JoinedSetsTest {
    private data class Edge(val from: Int, val to: Int, val weight: Long)

    private fun Random.edges(nodes: Int, count: Int, weights: Int) =
        List(count) { Edge(nextInt(nodes), nextInt(nodes), nextInt(weights).toLong()) }

    private fun plainly(edges: List<Edge>, sets: JoinedSets): List<Pair<Int, Int>> = edges
        .map { Edge(minOf(it.from, it.to), maxOf(it.from, it.to), it.weight) }
        .sortedWith(compareBy(Edge::weight, Edge::from, Edge::to))
        .filter { sets.join(it.from, it.to) }
        .map { it.from to it.to }

    private fun byParts(edges: List<Edge>, sets: JoinedSets): List<Pair<Int, Int>> {
        val weighted = WeightedEdges().also { all -> edges.forEach { all.add(it.from, it.to, it.weight) } }
        return buildList { sets.joinByLeast(weighted) { a, b -> add(a to b) } }
    }

    private fun check(edges: List<Edge>, nodes: Int, joined: List<Pair<Int, Int>> = emptyList()) {
        fun sets() = JoinedSets(nodes).also { sets -> joined.forEach { (a, b) -> sets.join(a, b) } }
        val expected = plainly(edges, sets())
        assertEquals(expected, byParts(edges, sets()))
        assertEquals(expected, byParts(edges.shuffled(Random(5)).map { Edge(it.to, it.from, it.weight) }, sets()))
    }

    @Test
    fun choosesWhatSortingAllEdgesChooses() {
        val random = Random(555)
        repeat(30) {
            val nodes = 2 + random.nextInt(2000)
            check(random.edges(nodes, random.nextInt(5 * nodes), 100_000), nodes)
        }
    }

    @Test
    fun edgesOfTheSameWeightAreTakenByTheirEnds() {
        val random = Random(12)
        for (weights in listOf(1, 2)) repeat(4) { check(random.edges(2000, 10_000, weights), 2000) }
    }

    @Test
    fun whatNoEdgeJoinsStaysApart() {
        val random = Random(808)
        val edges = List(20_000) {
            val island = 500 * random.nextInt(8)
            Edge(island + random.nextInt(500), island + random.nextInt(500), random.nextInt(1000).toLong())
        }
        check(edges, 4000)
        val sets = JoinedSets(4000)
        byParts(edges, sets)
        assertEquals(8, sets.groupCount)
    }

    @Test
    fun whatWasJoinedBeforeNeedsNoEdge() {
        val random = Random(909)
        check(random.edges(3000, 15_000, 5000), 3000, List(2000) { random.nextInt(3000) to random.nextInt(3000) })
    }

    @Test
    fun nothingToJoin() {
        check(emptyList(), 5)
        check(listOf(Edge(0, 0, 1)), 1)
    }
}
