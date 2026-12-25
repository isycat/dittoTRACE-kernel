package dittotrace.board.checks

import dittotrace.board.ItemKey
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertEquals

class CopperPiecesTest {
    private val nets = "(net 0 \"\") (net 1 \"A\") (net 2 \"B\")"
    private val scope = CheckScope(
        book(nets + track(0, 10, 1) + track(10, 20, 1) + track(20, 30, 2) + track(31, 40, 1) + track(35, 38, 1, "B.Cu")),
        BoardSurroundings(),
    )

    private fun track(from: Int, to: Int, net: Int, layer: String = "F.Cu") =
        "(segment (start $from 0) (end $to 0) (width 0.2) (layer \"$layer\") (net $net))"

    private fun pieces(byNet: Boolean, reach: Int, vararg seeds: Int): List<List<Int>> =
        CopperPieces(scope, Layer.FRONT_COPPER, byNet, reach)
            .around(seeds.map { checkNotNull(scope.view[ItemKey(it)]) }).map { piece -> piece.items.map { it.key.handle } }

    @Test
    fun whatTouchesIsOnePiece() = assertEquals(listOf(listOf(0, 1, 2), listOf(3)), pieces(byNet = false, 1000, 0, 1, 2, 3, 4))

    @Test
    fun onlyThePiecesOfTheSeedsAreLookedFor() = assertEquals(listOf(listOf(0, 1, 2)), pieces(byNet = false, 1000, 2))

    @Test
    fun otherNetsAreApart() = assertEquals(listOf(listOf(0, 1), listOf(2)), pieces(byNet = true, 1000, 1, 2))

    @Test
    fun whatIsNearIsJoinedWhereItIsAskedFor() = assertEquals(listOf(listOf(0, 1, 2, 3)), pieces(byNet = false, MM, 3))

    private companion object {
        const val MM = 1_000_000
    }
}
