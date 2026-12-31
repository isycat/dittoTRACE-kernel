package dittotrace.board.zones.teardrops

import dittotrace.board.Board
import dittotrace.board.TeardropStyle
import dittotrace.board.Track
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.rules.RuleSettings
import dittotrace.board.view.PadItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.zones.FINE
import dittotrace.board.zones.MM
import dittotrace.board.zones.book
import dittotrace.board.zones.kicadBook
import dittotrace.board.zones.nextId
import dittotrace.board.zones.zoneText
import dittotrace.geometry.Point
import dittotrace.geometry.outline
import dittotrace.geometry.toList
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val STYLE = "(teardrops (enabled yes) (curved_edges no) (allow_two_segments yes) (prefer_zone_connections yes))"

class MadeTeardropsTest {
    @Test
    fun aTrackThatCrossesAnItemHasATeardropFromEitherSide() {
        val track = segment("0 0", "0 20", width = "0.3")
        val hole = "(size 1 1) (drill 0.3) (layers \"*.Cu\") (net \"A\") $STYLE"
        val pad = "(footprint \"p\" (layer \"F.Cu\") (uuid \"${nextId()}\") (at 0 0) " +
            "(pad \"1\" thru_hole circle (at 0.1 10) $hole (uuid \"${nextId()}\")))"
        for (crossed in listOf(via("0.1 10", size = 1), pad)) {
            val book = book(track + crossed)
            val outlines = Teardrops(book).remade().outlines()
            assertEquals(2, outlines.size)
            val copper = buildList { book.facts.view.forEach { if (it is TrackItem || it is ViaItem || it is PadItem) add(it) } }
            for (p in outlines.flatMap { it.points.toList() }) assertTrue(copper.any { it.covers(p, FINE) }, "$p")
        }
    }

    @Test
    fun aTeardropKeepsItsClearanceFromOtherCopper() {
        val items = segment("0 0", "10 0", width = "0.2") + via("0 0", size = 2)
        val open = Teardrops(book(items)).remade().teardrops().single()
        val near = Teardrops(book(items + segment("1 0.6", "10 0.6", width = "0.2", net = "B"))).remade().teardrops().single()
        assertTrue(near.area().area < open.area().area)
        val edge = 500_000 - 200_000
        assertTrue(
            near.area().outline(0).points.toList().none {
                it.x > MM && it.y > edge
            },
            near.area().outline(0).points.toList().toString(),
        )
    }

    @Test
    fun theLargestTeardropOfALayerHasTheLowestPriorityOfThem() {
        val items = segment("0 0", "20 0", width = "0.2") + via("0 0", size = 1) + via("20 0", size = 2) +
            segment("0 0", "0 20", width = "0.2", layer = "B.Cu")
        val teardrops = Teardrops(book(items)).remade().teardrops()
        assertEquals(
            listOf(30_000, 30_001),
            teardrops.filter {
                Layer.FRONT_COPPER in it.layers
            }.sortedBy { -it.area().area }.map { it.priority },
        )
        assertEquals(listOf(30_000), teardrops.filter { Layer.BACK_COPPER in it.layers }.map { it.priority })
    }

    @Test
    fun aWiderTrackIsJoinedByATeardropToo() {
        val items = segment("0 0", "10 0", width = "0.2") + segment("10 0", "20 0", width = "1")
        assertEquals(0, Teardrops(book(items)).remade().teardrops().size)
        val teardrop = Teardrops(book(items, RuleSettings(trackTeardrops = TeardropStyle(isOn = true)))).remade().teardrops().single()
        assertEquals(Zone.Teardrop.AT_TRACK_END, teardrop.teardrop)
        assertTrue(teardrop.area().box.let { it.left < 10 * MM && it.right > 10 * MM })
    }

    @Test
    fun aTrackWithAnOpeningInTheMaskHasATeardropThereAsWell() {
        val open = "(segment (start 0 0) (end 10 0) (width 0.2) " +
            "(layers \"F.Cu\" \"F.Mask\") (solder_mask_margin 0.1) (net \"A\") (uuid \"${nextId()}\"))"
        val teardrops = Teardrops(book(open + via("0 0", size = 2))).remade().teardrops()
        val copper = teardrops.single { it.isOnCopper }
        val mask = teardrops.single { Layer.FRONT_MASK in it.layers }
        assertEquals(copper.id.next(), mask.id)
        assertTrue(mask.area().box.left <= copper.area().box.left - 100_000)
    }

    @Test
    fun whereAZoneJoinsAPadItsTeardropGoesOnceTheZoneIsFilled() {
        val pad = "(footprint \"p\" (layer \"F.Cu\") (uuid \"${nextId()}\") (at 0 0) (pad \"1\" smd rect (at 0 0) (size 2 2) " +
            "(layers \"F.Cu\") (net \"A\") $STYLE (uuid \"${nextId()}\")))"
        val items = pad + segment("0 0", "8 0", width = "0.2")
        val zone = zoneText("-5 -5, 5 -5, 5 5, -5 5", net = "A")
        assertEquals(1, Teardrops(book(items)).filled().board.teardrops().size)
        assertEquals(1, Teardrops(book(items + zone)).remade().teardrops().size)
        val filled = Teardrops(book(items + zone)).filled()
        assertEquals(0, filled.board.teardrops().size)
        assertTrue(filled.board.all<Zone>().single().isFilled)
    }

    @Test
    fun afterAnEditOnlyWhatItTouchesIsMadeAnew() {
        for ((name, endings) in listOf("issue11814" to arrayOf("kicad_pro", "kicad_dru"), "teardrop_spike" to emptyArray())) {
            val start = kicadBook(name, *endings) { board -> board.withoutTeardrops().withTeardrops { TeardropStyle(isOn = true) } }
            var before = start.after(Teardrops(start).remade())
            val handles = ArrayList<Int>()
            before.facts.board.items.forEach { handle, item -> if (item is Track || item is Via) handles += handle }
            for (i in handles.indices step maxOf(1, handles.size / 60)) {
                val edited = before.after(
                    before.facts.board.edited {
                        when (val item = before.facts.board.items[handles[i]]) {
                            is Track -> set(handles[i], item.moved())
                            is Via -> set(handles[i], item.copy(at = item.at + Point(50_000, 0)))
                            else -> Unit
                        }
                    },
                )
                val updated = Teardrops(edited).updated(before.facts)
                assertEquals(shapes(Teardrops(edited).remade()), shapes(updated), "$name after ${handles[i]}")
                before = edited.after(updated)
            }
        }
    }

    @Test
    fun anEditFarFromAllTeardropsLeavesThemAsTheyAre() {
        val first = book(segment("0 0", "10 0", width = "0.2") + via("0 0", size = 2) + segment("0 50", "10 50", width = "0.2", net = "B"))
        val made = first.after(Teardrops(first).remade())
        val far = made.facts.board.all<TrackSegment>().single { it.start.y == 50 * MM }
        val handle = made.facts.board.items.let { items ->
            var found = -1
            items.forEach { h, item -> if (item === far) found = h }
            found
        }
        val edited = made.after(made.facts.board.edited { set(handle, far.moved()) })
        val updated = Teardrops(edited).updated(made.facts)
        assertTrue(made.facts.board.teardrops().single() === updated.teardrops().single())
    }

    private fun shapes(board: Board) = board.teardrops().map { Triple(it.id, it.layers, it.area().outline(0).points.toList()) }.toSet()

    private fun segment(from: String, to: String, width: String, net: String = "A", layer: String = "F.Cu") =
        "(segment (start $from) (end $to) (width $width) (layer \"$layer\") (net \"$net\") (uuid \"${nextId()}\"))"

    private fun via(at: String, size: Int) =
        "(via (at $at) (size $size) (drill 0.3) (layers \"F.Cu\" \"B.Cu\") (net \"A\") $STYLE (uuid \"${nextId()}\"))"

    @Test
    fun aTeardropOnAnArcIsTheSameFromEitherEnd() {
        fun outline(from: String, to: String): List<Point> {
            val arc = "(arc (start $from) (mid 7.071068 2.928932) (end $to) (width 0.2) (layer \"F.Cu\") (net \"A\") " +
                "(uuid \"${nextId()}\"))"
            return Teardrops(book(arc + via("0 0", size = 2))).remade().teardrops().single().area().outline(0).points.toList()
        }
        assertEquals(outline("0 0", "10 10").toSet(), outline("10 10", "0 0").toSet())
    }
}
