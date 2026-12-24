package dittotrace.routing

import kotlin.test.Test
import kotlin.test.assertEquals

/** Routes what was routed in the sessions that KiCad's router is tested with, and compares the outcome with KiCad's. */
class ReplayTest {
    private fun replays(name: String, board: String? = null, hasProject: Boolean = true, hasRules: Boolean = false) =
        assertEquals(emptyList(), RouteLog(name, board).differences(hasProject, hasRules))

    @Test
    fun aRouteTakenBackAndForth() = replays("backspace1/pns", "backspace1")

    @Test
    fun aRouteThroughAProgrammer() = replays("issue22749-shove-weird-drag-track-end/pns", "pic_programmer")

    @Test
    fun aRoutePastViasOfItsNet() = replays("issue24132-shove-same-net-via/pns", "shove_same_net_via", hasRules = true)

    @Test
    fun aRouteThatShovesOthers() = replays("simple-shove-1/pns", "simple")
}
