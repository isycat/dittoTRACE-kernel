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

    @Test
    fun aCornerDraggedAroundSharpTurns() = replays("drag-acute-fallback/pns", "drag-walk-optimize", hasProject = false)

    @Test
    fun aTrackDraggedAroundOthers() = replays("drag-walk-optimize-a/drag-walk-optimize-a", "drag-walk-optimize")

    @Test
    fun aDraggedTrackThatKeepsWideCorners() = replays(
        "drag-walk-optimize-fix-corners/drag-walk-optimize-fix-corners",
        "drag-walk-optimize-fix-corners",
        hasProject = false,
    )

    @Test
    fun aLoneViaDraggedThroughOthers() = replays("issue23449-shove-lone-via-drag-crash/pns", "stickhub-extra-via")

    @Test
    fun aTrackDraggedThatShovesABus() = replays("simple-drag-shove-singlelayer/pns", "video-v10")

    @Test
    fun aTrackDraggedAroundTeardrops() = replays("walk-with-teardrops/pns-no-hug-2")

    @Test
    fun aTrackDraggedAgainstTheEdge() = replays("walk_drag_seg_against_board_edge/pns", "ultrasound")

    @Test
    fun aPairWithTheGapOfItsRules() = replays("issue21343-dp-incorrect-gap/pns")

    @Test
    fun aPairThatStartsWhereTracksGetNarrow() = replays("issue23820-start-from-neckdown/pns", hasRules = true)

    @Test
    fun aPairFromPadsOnOneLine() = replays("issue25096-broken-low-aspect-connection/pns")

    @Test
    fun aPairWithTheWidthOfItsRules() = replays("issue25266-incorrect-width/pns")
}
