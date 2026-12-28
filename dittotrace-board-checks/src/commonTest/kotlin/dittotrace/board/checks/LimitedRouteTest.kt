package dittotrace.board.checks

import dittotrace.board.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is asked of the lengths of nets, on boards of KiCad. */
class LimitedRouteTest {
    @Test
    fun aLeastLengthIsAskedOfEachRoute() {
        val rule = "(version 1) (rule long (condition \"A.inDiffPair('*')\") (constraint length (min 1000mm)))"
        val routes = KicadCase("diff_pair_uncoupled_tuning_drc").book(rules = rule).limitedRoutes()
        assertTrue(routes.isNotEmpty() && routes.all { it.isTooShort && !it.isTooLong && !it.isTime })
        assertTrue(routes.all { route -> route.items.isNotEmpty() && route.items.all { it.net == route.net } })
    }

    @Test
    fun theLongestOfAGroupIsTheLimitOfTheOthers() {
        val routes = kicadBook("skew_group_matched_drc").limitedRoutes()
        assertTrue(routes.any { it.isTooShort } && routes.none { it.isTooLong })
        assertTrue(routes.any { it.amount == it.most })
    }

    @Test
    fun netsWithLengthsAreKnownBeforeTheyAreLaid() {
        val path = "skew_group_matched_drc"
        val bare = kicadBook(path) { board ->
            board.edited { board.items.forEach { handle, item -> if (item is Track) remove(handle) } }
        }
        val nets = kicadBook(path).limitedRoutes().mapTo(HashSet()) { it.net }
        assertTrue(nets.isNotEmpty() && bare.netsWithLengths().containsAll(nets))
        assertEquals(emptySet(), KicadCase(path).book(rules = null).netsWithLengths())
    }
}
