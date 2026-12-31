package dittotrace.board.handles

import dittotrace.board.BoardText
import dittotrace.board.Dimension
import dittotrace.board.bar
import dittotrace.board.knee
import dittotrace.board.textPlace
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.handles.HandleId
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DimensionHandlesTest {
    private val bench = Bench()

    private fun dimension(kind: Dimension.Kind, text: Point = Point.ZERO, end: Point = at(1000, 0)) = Dimension(
        bench.nextId(),
        kind,
        Point.ZERO,
        end,
        BoardText(bench.nextId(), StyledText("A", TextFormat(Point(MM, MM))), text, Layer.FRONT_SILK),
    )

    private fun Dimension.moved(index: Int, to: Point) = checkNotNull(handles()).moved(HandleId(index), to) as Dimension

    @Test
    fun onlyWhatIsMeasuredMovesWithOthers() {
        val aligned = dimension(Dimension.Aligned(200_000))
        val handles = checkNotNull(aligned.handles())
        assertEquals(listOf(0, 1), handles.all.filter { it.isPickable }.map { it.id.index })
        assertEquals(5, handles.all.size)
        val both = handles.shifted(setOf(HandleId(0), HandleId(1)), at(5, 7)) as Dimension
        assertEquals(at(5, 7) to at(1005, 7), both.start to both.end)
    }

    @Test
    fun anAlignedLineMovesSquareToWhatItMeasures() {
        val aligned = dimension(Dimension.Aligned(200_000))
        val side = checkNotNull(aligned.bar).a.y / 200_000
        for (index in 3..4) {
            val far = aligned.moved(index, at(333, 500 * side))
            assertEquals(Dimension.Aligned(500_000), far.kind)
            assertEquals(Dimension.Aligned(-300_000), aligned.moved(index, at(-20, -300 * side)).kind)
        }
    }

    @Test
    fun anOrthogonalLineTurnsWhereItIsTakenAround() {
        val orthogonal = dimension(Dimension.Orthogonal(200_000), end = at(1000, 600))
        assertEquals(Dimension.Orthogonal(-300_000), orthogonal.moved(3, at(500, -300)).kind)
        assertEquals(Dimension.Orthogonal(1_400_000, isVertical = true), orthogonal.moved(3, at(1400, 300)).kind)
        assertEquals(Dimension.Orthogonal(300_000), orthogonal.moved(3, at(500, 300)).kind)
    }

    @Test
    fun aFreeTextKeepsItsPlaceBesideTheLine() {
        val aligned = dimension(Dimension.Aligned()).moved(2, at(250, 40))
        assertEquals(Dimension.TextPlace.FREE to at(250, 40), aligned.lines.textPlace to aligned.textPlace)
        assertEquals(at(500, 40), aligned.moved(1, at(2000, 0)).textPlace)
        val upright = aligned.moved(1, at(0, 1000))
        assertEquals(at(-40, 250), upright.textPlace)
    }

    @Test
    fun theLineOfARadiusGoesOnStraight() {
        val radius = dimension(Dimension.Radial(300_000), at(1500, 0))
        assertEquals(at(1300, 0), radius.knee)
        val longer = radius.moved(3, at(1600, 40))
        assertEquals(at(1600, 0) to at(1800, 0), longer.knee to longer.text.at)
        val turned = radius.moved(1, at(0, 1000))
        assertEquals(at(0, 1300) to at(200, 1300), turned.knee to turned.text.at)
        assertEquals(at(1300, 200), radius.moved(2, at(1310, 200)).text.at)
    }

    @Test
    fun theTextOfALeaderGoesWithItsEnd() {
        val leader = dimension(Dimension.Leader(), at(1200, 0))
        assertEquals(at(1210, 30), leader.moved(1, at(1010, 30)).text.at)
        assertEquals(at(1200, 0), leader.moved(0, at(-10, 0)).text.at)
    }

    @Test
    fun aCenterMarkTurnsByEighths() {
        val center = dimension(Dimension.Center)
        assertEquals(2, checkNotNull(center.handles()).all.size)
        assertNull(center.bar)
        val turned = center.moved(1, at(480, 500))
        assertTrue(Segment(turned.start, turned.end).run { b.x == b.y && b.x in 470_000..510_000 }, "${turned.end}")
    }
}
