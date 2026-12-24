package dittotrace.board.connectivity

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.NetItem
import dittotrace.board.Nets
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.placed
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.Table
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val OTHER_NET = 2

class ConnectivityTest {
    @Test
    fun clustersAreWhatIsJoinedAndGapsJoinThem() {
        for (name in listOf("issue22267", "issue17429", "issue16182", "issue14559", "issue8909")) {
            val joined = Connectivity.of(kicadBoard(name)).settled()
            var checked = 0
            for (net in joined.board.nets.table.handles.toList().filter { it != Nets.NONE }) {
                val wiring = joined.wiring(net)
                checkClusters(joined, wiring)
                val alone = wiring.clusters.count { it.isOrphaned && it.nodes.size == 1 && it.nodes[0] is Node.Island }
                assertEquals(maxOf(0, wiring.clusters.size - alone - 1), wiring.gaps.size, "$name, net $net")
                if (wiring.clusters.isNotEmpty()) checked++
            }
            assertTrue(checked > 0, name)
        }
    }

    /** Each node is in one cluster, all nodes of a cluster can be reached from the first, and none of another. */
    private fun checkClusters(joined: Connectivity, wiring: NetWiring) {
        val seen = HashSet<Node>()
        for (cluster in wiring.clusters) {
            val reached = linkedSetOf(cluster.nodes[0])
            val open = ArrayDeque(reached)
            while (open.isNotEmpty()) {
                joined.neighbours(open.removeFirst()).filterTo(open) { it.net == wiring.net && reached.add(it) }
            }
            assertEquals(cluster.nodes.toSet(), reached)
            assertTrue(cluster.nodes.all(seen::add))
        }
    }

    @Test
    fun viaKeepsItsNetWhereAZoneOfAnotherComesOverIt() {
        val joined = Connectivity.of(kicadBoard("issue24312/issue24312")).settled()
        val via = joined.board.viaOnZones()
        assertEquals(setOf("GND"), joined.zoneNets(via))
        val moved = joined.after(joined.board.withZonesMoved("+3V3", MM)).settled()
        assertTrue("+3V3" in moved.zoneNets(via))
        assertEquals("GND", moved.netName(via))
    }

    @Test
    fun viaTakesTheNetOfTheZoneThatIsLeft() {
        val before = Connectivity.of(kicadBoard("issue24312/issue24312")).settled()
        val via = before.board.viaOnZones()
        val both = before.after(before.board.withZonesMoved("+3V3", MM)).settled()
        val left = both.after(both.board.withZonesMoved("GND", 100 * MM)).settled()
        assertEquals("+3V3", left.netName(via))
        assertEquals("GND", both.netName(via))
    }

    private fun Board.viaOnZones(): Int = items.handles.toList().single { (items[it] as? Via)?.at == mm(151.8, 105.1) }

    private fun Board.withZonesMoved(net: String, right: Int): Board = edited {
        items.forEach { handle, item ->
            if (item is Zone && nets.name(item.net) == net) set(handle, item.placed(Transform(Point(right, 0))))
        }
    }

    private fun Connectivity.netName(handle: Int) = board.nets.name(nodesOfItem(handle).single().net).also {
        assertEquals(it, board.nets.name((board.items[handle] as Via).net))
    }

    private fun Connectivity.zoneNets(via: Int): Set<String> =
        nodesOfItem(via).flatMap(::neighbours).map { board.nets.name((it as Node.Island).net) }.toSet()

    @Test
    fun netsSpreadFromPads() {
        val board = boardOf(
            footprint(pad(Point.ZERO)),
            track(Point.ZERO, mm(5.0), net = Nets.NONE),
            via(mm(5.0), net = OTHER_NET),
            via(mm(5.0), net = OTHER_NET).copy(isFree = true),
            track(mm(8.0), mm(9.0), net = OTHER_NET),
        )
        val nets = Connectivity.of(board).settled().board.items.items.toList().drop(1).map { (it as NetItem).net }
        assertEquals(listOf(NET, NET, OTHER_NET, OTHER_NET), nets)
    }

    @Test
    fun gapsAreTheShortest() {
        val board = boardOf(
            footprint(pad(Point.ZERO), pad(mm(10.0))),
            track(Point.ZERO, mm(4.0)),
            footprint(pad(mm(10.0, 3.0))),
        )
        val gaps = Connectivity.of(board).wiring(NET).gaps
        assertEquals(setOf(setOf(mm(4.0), mm(10.0)), setOf(mm(10.0), mm(10.0, 3.0))), gaps.map { setOf(it.from.at, it.to.at) }.toSet())
    }

    @Test
    fun gapsWhileMovingLeadToWhatStays() {
        val board = boardOf(footprint(pad(Point.ZERO), pad(mm(2.0))), footprint(pad(mm(10.0))), footprint(pad(mm(-9.0))))
        val gaps = Connectivity.of(board).gapsWhileMoving(listOf(0), mm(-3.0))
        assertEquals(listOf(MovingGap(NET, mm(-3.0), mm(-9.0)), MovingGap(NET, mm(-3.0), mm(-1.0))), gaps)
    }

    @Test
    fun routeIsTheShortestWay() {
        val board = boardOf(
            footprint(pad(Point.ZERO)),
            footprint(pad(mm(10.0))),
            track(Point.ZERO, mm(10.0)),
            track(Point.ZERO, mm(5.0, 5.0)),
            track(mm(5.0, 5.0), mm(10.0)),
            footprint(pad(mm(30.0))),
        )
        val joined = Connectivity.of(board)
        val (from, to, apart) = listOf(0, 1, 5).map { joined.nodes(padKey(it)).single() }
        val route = checkNotNull(joined.route(from, to))
        assertEquals(listOf(0, 2, 1), route.nodes.map { it.key.handle })
        assertEquals(10L * MM, route.length)
        assertNull(joined.route(from, apart))
    }

    @Test
    fun endsOfTracksAreLoose() {
        val board = boardOf(
            footprint(pad(Point.ZERO)),
            track(Point.ZERO, mm(5.0)),
            track(mm(5.0), mm(9.0)),
            via(mm(5.0)),
        )
        val joined = Connectivity.of(board)
        assertNull(joined.looseEnd(ItemKey(1), isPadEnough = true))
        assertEquals(mm(9.0), joined.looseEnd(ItemKey(2), isPadEnough = true))
        assertEquals(mm(5.0), joined.looseEnd(ItemKey(3), isPadEnough = true))
    }

    @Test
    fun islandsWithoutAPadAreLoose() {
        val islands = arrayOf(mm(-1.0, -1.0) to mm(1.0, 1.0), mm(4.0, -1.0) to mm(6.0, 1.0))
        val loose = Connectivity.of(boardOf(footprint(pad(Point.ZERO)), zone(NET, *islands))).looseIslands(1).values.single()
        assertEquals(listOf(1), loose.unconnected)
        assertEquals(listOf(0), loose.joinedOnce)
    }

    /** Checked by hand against a new one, since the nodes of the two are not the same objects. */
    @Test
    fun editedBoardIsJoinedAsIfAnew() {
        val random = Random(1)
        for (name in listOf("issue22267", "issue16182", "issue17429")) {
            var joined = Connectivity.of(kicadBoard(name))
            repeat(12) {
                val board = joined.board.edited { repeat(4) { change(random, joined.board) } }
                joined = joined.after(board).also { check(Connectivity.of(board), it) }
                if (it % 3 == 0) joined = joined.settled().also { settled -> check(Connectivity.of(settled.board), settled) }
            }
        }
    }

    private fun Table.Editor<BoardItem>.change(random: Random, board: Board) {
        val handle = board.items.handles.toList().random(random)
        val item = find(handle) ?: return
        val offset = Transform(Point(random.nextInt(-MM, MM), random.nextInt(-MM, MM)))
        when (item) {
            is TrackSegment -> if (random.nextInt(4) == 0) remove(handle) else set(handle, item.copy(end = offset.apply(item.end)))
            is Via -> add(item.copy(at = offset.apply(item.at)))
            is Footprint -> set(handle, item.copy(transform = item.transform.copy(offset = offset.apply(item.at))))
            is Zone -> set(handle, item.placed(offset))
            else -> remove(handle)
        }
    }

    private fun check(expected: Connectivity, actual: Connectivity) {
        for (net in expected.board.nets.table.handles.toList()) {
            assertEquals(told(expected, net), told(actual, net), "net $net")
        }
        for (handle in expected.board.items.handles.toList()) {
            assertEquals(links(expected, handle), links(actual, handle), "item $handle")
        }
    }

    private fun told(joined: Connectivity, net: Int): String =
        joined.wiring(net).run { "${clusters.map { it.nodes }} ${gaps.map { listOf(it.from.at, it.from.node, it.to.at, it.to.node) }}" }

    private fun links(joined: Connectivity, handle: Int) = joined.nodesOfItem(handle).map { "$it ${joined.neighbours(it)}" }

    @Test
    fun onlyNetsAroundAnEditAreWorkedOutAgain() {
        val before = Connectivity.of(boardOf(footprint(pad(Point.ZERO)), footprint(pad(mm(10.0), OTHER_NET)), track(Point.ZERO, mm(1.0))))
        val after = before.after(before.board.edited { set(2, track(Point.ZERO, mm(2.0))) })
        assertSame(before.wiring(OTHER_NET), after.wiring(OTHER_NET))
        assertNotSame(before.wiring(NET), after.wiring(NET))
        assertSame(before.nodes(padKey(0)).single(), after.nodes(padKey(0)).single())
    }
}
