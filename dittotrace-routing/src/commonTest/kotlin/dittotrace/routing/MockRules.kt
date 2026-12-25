package dittotrace.routing

import dittotrace.geometry.CornerMode
import dittotrace.geometry.Disc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add

/** The rules that KiCad's own tests of its router use. */
internal open class MockRules : RoutingRules {
    var copper = 200_000
    var holeToHole = 220_000
    var holeToCopper = 210_000
    var physical = 0
    var physicalHole = 0
    override var hasPhysicalRules = false

    override fun clearance(a: RoutedItem, b: RoutedItem, isLenient: Boolean): Int {
        val shared = a.layers.intersection(b.layers)
        val isSame = a.net != NoNet.NEVER && a.net == b.net
        val isExempt = isSame || a.isFreePad || b.isFreePad
        var needed = 0
        if (!shared.isNone) {
            val isAnyHole = a is Hole || b is Hole
            if (!isExempt) {
                needed = if (a is Hole && b is Hole) {
                    holeToHole
                } else if (isAnyHole) {
                    holeToCopper
                } else {
                    copper
                }
            }
            if (isAnyHole) needed = maxOf(needed, physicalHole)
            needed = maxOf(needed, physical)
        }
        return if (isExempt && needed == 0) -1 else needed
    }

    override val leniency: Int get() = 10
}

/** The nets 1 and 2 are a pair. */
internal class PairRules : MockRules() {
    override fun coupledNet(net: Int): Int? = if (net in 1..2) 3 - net else null
    override fun polarity(net: Int): Int = if (net == 1) {
        1
    } else if (net == 2) {
        -1
    } else {
        0
    }
    override fun pairOf(item: RoutedItem): NetPair? = if (item.net in 1..2) NetPair(1, 2) else null
}

internal val FRONT = LayerRange.of(0)
internal val BOTH = LayerRange.of(0, 1)

internal fun worldOf(rules: RoutingRules, vararg items: RoutedItem, mode: CornerMode = CornerMode.MITERED_45): World =
    World(rules, mode).also { world ->
        world.largestClearance = 10_000_000
        for (item in items) world.add(item)
    }

internal fun via(x: Int, y: Int, net: Int, diameter: Int = 50_000, drill: Int = 10_000) =
    RoutedVia(Point(x, y), ViaForm(listOf(diameter), drill, BOTH), net)

internal fun pad(x: Int, y: Int, net: Int, radius: Int = 500_000, isFree: Boolean = false) =
    Solid(Point(x, y), Disc(Point(x, y), radius), FRONT, net, isFreePad = isFree)

internal fun track(a: Point, b: Point, net: Int, width: Int = 250_000) = RoutedSegment(Segment(a, b), width, FRONT, net)

internal fun line(net: Int, vararg numbers: Int, width: Int = 250_000): Line {
    val path = Polyline()
    for (i in numbers.indices step 2) path.add(numbers[i], numbers[i + 1])
    return Line(path, width, FRONT, net)
}
