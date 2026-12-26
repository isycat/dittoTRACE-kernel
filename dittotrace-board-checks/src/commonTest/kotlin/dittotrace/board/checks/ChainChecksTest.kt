package dittotrace.board.checks

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.Nets
import dittotrace.board.find
import dittotrace.board.lengths.ChainMeter
import dittotrace.board.lengths.ChainRoute
import dittotrace.board.lengths.RouteMeter
import dittotrace.board.lengths.chainBridges
import dittotrace.board.lengths.totalLength
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Point
import dittotrace.geometry.distanceTo
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChainChecksTest {
    private fun rule(constraints: String, condition: String = "A.NetClass == 'Default'") =
        "(version 1) (rule r (condition \"$condition\") $constraints)"

    /** A board of KiCad's with some nets in a chain, and with the pads at its ends where there are any. */
    private fun chained(board: Board, chain: String, first: Uuid? = null, last: Uuid? = null, isPart: (String) -> Boolean): Board {
        val nets = board.nets.edited {
            board.nets.table.forEach { handle, net ->
                if (isPart(net.name)) set(handle, net.copy(chain = chain, firstEnd = first, lastEnd = last))
            }
        }
        return board.copy(nets = nets)
    }

    private fun Board.padOf(net: String): Uuid = all<Footprint>().flatMap { it.pads }.last { nets.name(it.net) == net }.id

    private fun messages(path: String, rules: String, check: BoardCheck, change: (Board) -> Board): List<String> {
        val case = KicadCase("net_chains/$path")
        return case.book(change(case.board), rules).faults(check).map { it.text }
    }

    private fun isNumbered(net: String) = net.startsWith("/NET_")

    private fun chainFaults(path: String, most: Int): Int =
        messages(path, rule("(constraint net_chain_length (min 0mm) (max ${most}mm))"), BoardCheck.LENGTH) { board ->
            chained(board, "SIG", isPart = ::isNumbered)
        }.size

    @Test
    fun aFootprintAddsTheFarthestTwoOfItsPads() {
        assertEquals(0, chainFaults("chain_bridging_3pad_2net", 26))
        assertEquals(1, chainFaults("chain_bridging_3pad_2net", 22))
        assertEquals(0, chainFaults("chain_bridging_3pad_3net", 36))
        assertEquals(1, chainFaults("chain_bridging_3pad_3net", 32))
        assertEquals(0, chainFaults("chain_bridging_4pad", 27))
        assertEquals(1, chainFaults("chain_bridging_4pad", 24))
    }

    @Test
    fun aFootprintWithOneNetAddsNothing() = assertEquals(0, chainFaults("chain_bridging_3pad_1net", 21))

    /** The length that footprints add between pads at [places], which are net and millimetres. */
    private fun bridging(vararg places: Pair<String, Double>): Double {
        val pads = places.withIndex().joinToString(" ") { (i, place) ->
            "(pad \"$i\" smd circle (at ${place.second} 0) (size 0.5 0.5) (layers \"F.Cu\") (net \"${place.first}\"))"
        }
        val items = ArrayList<PadItem>()
        book("(footprint \"f\" (layer \"F.Cu\") (at 0 0) $pads)").facts.view.forEach { if (it is PadItem) items += it }
        return chainBridges(items).totalLength()
    }

    @Test
    fun aBridgeIsAsLongAsItsPadsAreApart() {
        assertEquals(2.0 * MM, bridging("/A" to -1.0, "/B" to 1.0), 1.0)
        assertEquals(5.0 * MM, bridging("/A" to -2.5, "/A" to 0.0, "/B" to 2.5), 1.0)
        assertEquals(5.0 * MM, bridging("/A" to -2.5, "/B" to 0.0, "/C" to 2.5), 1.0)
        assertEquals(6.0 * MM, bridging("/A" to -3.0, "/A" to -1.0, "/B" to 1.0, "/B" to 3.0), 1.0)
        assertEquals(0.0, bridging("/A" to -2.0, "/A" to 0.0, "/A" to 2.0))
    }

    private val stubs = rule("(constraint stub_length (min 0mm) (max 5mm))")

    private fun Board.withTrunk(first: String, last: String, vararg between: String): Board {
        val ends = padOf(first) to padOf(last)
        return copy(
            nets = nets.edited {
                for (name in listOf(first, last) + between) {
                    val handle = nets.find(name)!!
                    val firstEnd = ends.first.takeIf { name == first }
                    set(handle, nets[handle].copy(chain = "SIG", firstEnd = firstEnd, lastEnd = ends.second.takeIf { name == last }))
                }
            },
        )
    }

    @Test
    fun onlyANetBesideTheTrunkIsAStub() {
        val found = messages("stub_length", stubs, BoardCheck.STUB_LENGTH) { it.withTrunk("/TRUNK_A", "/TRUNK_C", "/MID_B") }
        assertEquals(1, found.size)
        assertContains(found[0], "'/MID_B'")
    }

    @Test
    fun aChainOfTwoNetsWithAnEndEachHasNoStubs() =
        assertEquals(emptyList(), messages("stub_length_two_net", stubs, BoardCheck.STUB_LENGTH) { it.withTrunk("/A", "/B") })

    @Test
    fun theWayInsideAPartCountsForAStub() {
        val found = messages("stub_length_pad_to_die", stubs, BoardCheck.STUB_LENGTH) { board ->
            val pad = board.padOf("/MID_B")
            board.withTrunk("/TRUNK_A", "/TRUNK_C", "/MID_B").edited {
                board.items.forEach { handle, item ->
                    if (item is Footprint) {
                        set(
                            handle,
                            item.copy(
                                pads = item.pads.map {
                                    if (it.id ==
                                        pad
                                    ) {
                                        it.copy(lengthInPart = 10 * MM)
                                    } else {
                                        it
                                    }
                                },
                            ),
                        )
                    }
                }
            }
        }
        assertContains(found.joinToString(), "'/MID_B'")
    }

    private val returnPath = rule("(constraint length (min 0mm) (max 200mm)) (constraint return_path (layer \"B.Cu\"))")

    @Test
    fun aChainWithoutCopperUnderAPartOfItIsReportedOnce() {
        for ((path, net) in listOf("return_path_partial" to "/CHAIN_PARTIAL", "return_path_unshadowed" to "/CHAIN_FULL")) {
            val found = messages(path, returnPath, BoardCheck.RETURN_PATH) { board -> chained(board, "CHAIN") { it == net } }
            assertEquals(1, found.size, path)
        }
    }

    @Test
    fun aChainOverAZoneHasAReturnPath() {
        val found = messages("return_path_zone_bbox", returnPath, BoardCheck.RETURN_PATH) { board ->
            chained(chained(board, "COVERED") { it == "/CHAIN_COVERED" }, "BARE") { it == "/CHAIN_UNCOVERED" }
        }
        assertEquals(1, found.size)
        assertContains(found[0], "BARE")
    }

    @Test
    fun aReturnPathCanBeAskedOfCertainNets() {
        fun count(net: String): Int {
            val rules = returnPath.replace("(layer \"B.Cu\")", "(layer \"B.Cu\") $net")
            return messages("return_path_dual_zone", rules, BoardCheck.RETURN_PATH) { board ->
                chained(board, "RN") { it == "/CHAIN_RN" }
            }.size
        }
        assertEquals(0, count(""))
        assertTrue(count("(net \"GND\")") <= 1)
        assertTrue(count("(net \"GND*\")") <= 1)
        assertTrue(count("(net \"PWR_*\")") >= 1)
    }

    @Test
    fun netsOfAChainHaveALimitForEachOfThemToo() {
        val limits = rule("(constraint length (min 0mm) (max 5mm)) (constraint net_chain_length (min 0mm) (max 200mm))")
        val case = KicadCase("net_chains/length_with_chain")
        val book = case.book(chained(case.board, "SIG") { it == "/CHAIN_NET" }, limits)
        val nets = book.faults(BoardCheck.LENGTH).flatMap { it.items }.map { book.board.nets.name(book.facts.view[it]!!.net) }
        assertEquals(setOf("/CHAIN_NET", "/PLAIN_NET"), nets.toSet())
    }

    /** The way through a chain from the first pad of the footprint called [first] to the last of the one called [last]. */
    private fun route(path: String, first: String? = "FP_START", last: String? = "FP_END"): ChainRoute {
        val case = KicadCase("net_chains/$path")
        val parts = case.board.all<Footprint>()
        val start = parts.find { it.reference == first }?.pads?.first()?.id
        val end = parts.find { it.reference == last }?.pads?.last()?.id
        return route(case, start, end)
    }

    private fun route(case: KicadCase, start: Uuid?, end: Uuid?, bridgeDelay: Double = 0.0): ChainRoute {
        val book = case.book(chained(case.board, "SIG", start, end, ::isNumbered))
        val items = ArrayList<PlacedItem>()
        book.facts.view.forEach { item ->
            if (item.net != Nets.NONE && book.board.nets[item.net].chain == "SIG") items += item
        }
        return ChainRoute.of(items, start, end, RouteMeter(book.facts, book.settings), bridgeDelay)
    }

    @Test
    fun aTrunkIsAsLongAsItsParts() {
        val route = route("chain_topology_trunk")
        assertEquals(ChainRoute.State.WHOLE, route.state)
        assertEquals(100.0 * MM, route.length, 5.0 * MM)
        assertTrue(route.stubs.isEmpty())
    }

    @Test
    fun aBranchOfTheTrunkIsAStub() {
        val route = route("chain_topology_t_stub")
        val stub = route.stubs.single()
        assertTrue(stub.at.distanceTo(Point(57 * MM, 49 * MM)) <= 100)
        assertEquals(5.0 * MM, stub.length, MM / 4.0)
        assertEquals(50.0 * MM, route.length, 2.5 * MM)
    }

    @Test
    fun aRouteNeedsTwoEndsAndOneWayBetweenThem() {
        assertEquals(ChainRoute.State.WITHOUT_ENDS, route("chain_topology_missing_terminal", last = null).state)
        assertEquals(ChainRoute.State.APART, route("chain_topology_disconnected").state)
        assertEquals(ChainRoute.State.WITH_LOOPS, route("chain_topology_cycle").state)
    }

    /** As [route] between the footprints that are farthest left and right. */
    private fun wholeRoute(path: String, bridgeDelay: Double = 0.0): ChainRoute {
        val case = KicadCase("net_chains/$path")
        val parts = case.board.all<Footprint>().filter { it.pads.isNotEmpty() }.sortedBy { it.at.x }
        return route(case, parts.first().pads.first().id, parts.last().pads.first().id, bridgeDelay)
    }

    @Test
    fun theTrunkOfABranchedChainLeavesItsStubsOut() {
        assertEquals(50.0 * MM, wholeRoute("chain_length_daisy").length, 2.5 * MM)
        val branched = wholeRoute("chain_length_branched")
        assertEquals(50.0 * MM, branched.length, 2.5 * MM)
        assertEquals(3, branched.stubs.size)
    }

    /** What the parts between the nets of the chain add, and the delay of that for each of its millimetres. */
    private fun RuleBook.bridging(chain: String): Pair<Double, Double> =
        ChainMeter(facts, RouteMeter(facts, settings)).bridging(chain).let { it.total to it.delay }

    private fun joining(from: Double, to: Double, first: String, second: String): String =
        "(footprint \"f\" (layer \"F.Cu\") (at 0 0) " + listOf(from to first, to to second).withIndex().joinToString(" ") { (i, pad) ->
            "(pad \"$i\" smd circle (at ${pad.first} 0) (size 0.5 0.5) (layers \"F.Cu\") (net \"${pad.second}\"))"
        } + ")"

    @Test
    fun partsCountForTheChainTheyAreIn() {
        val items = joining(-1.5, 1.5, "/A", "/B") + joining(10.0, 13.0, "/B", "/C") + joining(20.0, 24.0, "/D", "/E")
        val book = book(items) { chained(chained(it, "X") { net -> net in "/A/B/C" }, "Y") { net -> net in "/D/E" } }
        assertEquals(6.0 * MM to 0.0, book.bridging("X"))
        assertEquals(4.0 * MM to 0.0, book.bridging("Y"))
        assertEquals(0.0 to 0.0, book.bridging("Z"))
        val far = book(joining(-1500.0, 1500.0, "/A", "/B")) { chained(it, "X") { true } }
        assertEquals(3000.0 * MM, far.bridging("X").first)
    }

    @Test
    fun partsDelayAsTheTuningProfileOfTheChainSays() {
        val book = kicadBook("net_chain_bridging_tuning_profiles")
        assertEquals(3.3 * MM to 0.0, book.bridging("CHAIN_1"))
        assertEquals(3.3 * MM to 3_300_000.0, book.bridging("CHAIN_2"))
    }

    @Test
    fun theTrunkHasTheDelayOfItsParts() {
        val route = wholeRoute("net_chain_trunk_delay", bridgeDelay = 5_900_000.0)
        assertEquals(50.0 * MM, route.length, 2.5 * MM)
        assertEquals(5 * 5_900_000.0, route.delay, 1.0)
    }

    @Test
    fun theLayersOfAPadThatNoTrackIsOnAreNoStubs() {
        fun pad(x: Int) = "(footprint \"f\" (layer \"F.Cu\") (at $x 0) (pad \"1\" thru_hole circle (at 0 0) (size 1 1) (drill 0.5) " +
            "(layers \"*.Cu\") (net \"/A\")))"
        val track = "(segment (start 0 0) (end 10 0) (width 0.2) (layer \"F.Cu\") (net \"/A\"))"
        val book = book(pad(0) + pad(10) + track) { board -> chained(board, "SIG") { it == "/A" } }
        val items = ArrayList<PlacedItem>()
        book.facts.view.forEach { items += it }
        val (start, end) = items.filterIsInstance<PadItem>().sortedBy { it.placed.at.x }.map { it.item.id }
        val route = ChainRoute.of(items.filter { it.net != Nets.NONE }, start, end, RouteMeter(book.facts, book.settings), 0.0)
        assertEquals(ChainRoute.State.WHOLE, route.state)
        assertEquals(10.0 * MM, route.length, 1.0)
        assertEquals(0, route.stubs.size)
    }
}
