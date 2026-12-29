package dittotrace.autorouting

import dittotrace.geometry.Point
import dittotrace.routing.LayerRange
import dittotrace.routing.ViaForm
import kotlin.test.Test
import kotlin.test.assertEquals

class NetPlanTest {
    private val lattice = Lattice(Point(0, 0), pitch = 100_000, width = 10, height = 10, layers = 1)
    private val sizes = SizeClass(0, intArrayOf(200_000), ViaForm(listOf(600_000), 300_000, LayerRange.of(0)), holeToHole = 250_000)
    private val parts = List(4) { Part(listOf(Runs()), null, emptyMap()) }
    private val plan = NetPlan(net = 1, number = 1, sizes, parts, emptyList())

    @Test
    fun linksAreHeldByOthersInAnyOrder() {
        // The first two hang on ones that come after them.
        val news = listOf(link(2, from = 3, to = onLink(1)), link(1, from = 2, to = onLink(0)), link(0, from = 0, to = 1))
        assertEquals(news.toSet(), plan.replace(emptySet(), news).toSet())
        assertEquals(news.toSet(), plan.links.toSet())
    }

    @Test
    fun linksThatHangOnNothingAreLeftOut() {
        val first = link(0, from = 0, to = 1)
        plan.replace(emptySet(), listOf(first))
        val news = listOf(link(2, from = 3, to = onLink(0)), link(3, from = 2, to = 1))
        assertEquals(listOf(news[1]), plan.replace(setOf(first), news))
        assertEquals(listOf(news[1]), plan.links)
    }

    private fun onLink(number: Int): Int = parts.size + number

    private fun link(number: Int, from: Int, to: Int): Link =
        Link(number, sizes, intArrayOf(0, 1), Ends(from, to, null to null), Missing(from, to, Window(0, 0, 1, 0)), lattice)
}
