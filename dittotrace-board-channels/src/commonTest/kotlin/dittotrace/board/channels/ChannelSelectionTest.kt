package dittotrace.board.channels

import dittotrace.board.Board
import dittotrace.board.Conductor
import dittotrace.board.Footprint
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.moved
import dittotrace.geometry.Point
import dittotrace.model.UuidPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ChannelSelectionTest {
    private val sheet = "/io_drivers_pp/bank0/out01/"
    private val board = kicadBoard("vme-wren")

    private fun Board.partsOn(sheet: String): List<Int> = ArrayList<Int>().also { list ->
        items.forEach { handle, item ->
            if ((item as? Footprint)?.origin?.sheetName ==
                sheet
            ) {
                list += handle
            }
        }
    }

    private fun Channels.plan(parts: List<Int>, allowsMissing: Boolean = false): ChannelPlan? =
        selection(parts).run { plan(candidates(allowsMissing)) }

    @Test
    fun partsOfASheetAreFoundOnItsTwins() {
        val channels = channelsOf(board)
        val parts = board.partsOn(sheet)
        assertEquals(11, parts.size)
        val plan = assertNotNull(channels.plan(parts))
        assertEquals(15, plan.targets.size)
        assertTrue(plan.targets.keys.all { it.parts.size == 11 })
        assertEquals(15, channels.plan(parts.take(4))?.targets?.size)
        assertEquals(parts.toSet(), channels.selection(parts.take(1)).expanded(toLargest = true))
    }

    @Test
    fun selectionBecomesLinkedChannels() {
        val channels = channelsOf(board)
        val plan = assertNotNull(channels.plan(board.partsOn(sheet)))
        val done = channels.withRepeated(plan, isLinked = true)
        assertTrue(done.all<Track>().size > board.all<Track>().size)
        val anchor = board.handles.getValue(plan.anchor)
        fun place(of: Board, handle: Int) = (of.items[handle] as Footprint).at
        val pairs = plan.targets.values.map { it.pairs }
        val straight = pairs.filter { board.turn(it.getValue(anchor)) == board.turn(anchor) }
        assertTrue(straight.isNotEmpty())
        for (map in straight) {
            for ((own, other) in map) {
                assertEquals(place(board, map.getValue(anchor)) + place(board, own) - place(board, anchor), place(done, other))
            }
        }
        val areas = done.all<Zone>().filter { it.rule?.placesFootprints == true }
        assertEquals(board.all<Zone>().count { it.rule?.placesFootprints == true } + 16, areas.size)
        val linked = areas.mapNotNull { it.rule?.repetition }
        assertEquals(1 to 16, linked.map { it.link }.toSet().size to linked.map { it.options.anchor }.toSet().size)

        // A part that is moved out of the area still counts, because the group says what is in the channel.
        val source = areas.first { it.rule?.repetition?.options?.anchor == plan.anchor }
        val area = done.handles.getValue(source.id)
        val (own, other) = straight.first().entries.first { it.key != anchor }
        val outside = Point(checkNotNull(source.outline).outline.box.right + 10 * MM, place(done, own).y)
        val moved = done.edited { set(own, checkNotNull(get(own)).moved(outside - place(done, own))) }
        val updated = assertNotNull(channelsOf(moved).withLinkedUpdated(area).board)
        assertEquals(place(done, other) + outside - place(done, own), place(updated, other))
        repeatingAgainSettles(updated.withUnlinked(updated.areaHandles()), area)
    }

    /** The via and the end of its track stand out over the edge of the new area, but touch no copper. */
    @Test
    fun tracksThatStandOutOfTheAreaAreCopied() {
        val board = kicadBoard("issue21739/topology_mismatch")
        val channels = channelsOf(board)
        val plan = assertNotNull(channels.plan(board.partsOn("/i2c_thingy_ch0/")))
        val done = channels.withRepeated(plan)
        val place = mm(134.8625, 90.9475)
        val area = done.all<Zone>().first { it.rule?.placesFootprints == true && place in checkNotNull(it.outline).outline.box }
        val via = done.all<Via>().single { it.at == place }
        assertEquals("GND", done.nets.name(via.net))
        val sides = listOf(mm(0.3, 0.0), mm(-0.3, 0.0), mm(0.0, 0.3), mm(0.0, -0.3))
        assertFalse(sides.all { checkNotNull(area.outline).outline.contains(place + it) })
    }

    private fun Board.turn(handle: Int) = (items[handle] as Footprint).transform.rotation

    private fun Board.areaHandles(): List<Int> = ArrayList<Int>().also { list ->
        items.forEach { handle, item ->
            if ((item as? Zone)?.rule?.placesFootprints ==
                true
            ) {
                list += handle
            }
        }
    }

    /** Repeats the area several times. The new tracks are on nets of the channels they are in, and their number stays the same. */
    private fun repeatingAgainSettles(start: Board, area: Int) {
        val counts = ArrayList<Int>()
        var now = start
        repeat(3) {
            val before = now.all<Conductor>().mapTo(HashSet()) { it.id }
            val channels = channelsOf(now)
            val reference = checkNotNull(channels.area(area))
            now = channels.repeated(reference, channels.areas - reference)
            for (channel in channelsOf(now).areas) {
                if (channel.area == area ||
                    channels.match(reference, checkNotNull(channels.area(channel.area!!))) !is ChannelMatch.Same
                ) {
                    continue
                }
                val nets = channel.on.nets(channel.parts)
                val new = now.all<Track>().filter {
                    it.id !in before && channel.outline.contains(it.start) &&
                        channel.outline.contains(it.end)
                }
                assertTrue(new.all { it.net in nets })
            }
            counts += now.all<Conductor>().size
        }
        assertEquals(counts[1], counts[2])
    }

    @Test
    fun partsThatOneTwinLacksCanBeLeftOut() {
        val other = "/io_drivers_pp/bank1/out23/"
        val elsewhere = HashSet<Int>()
        board.all<Footprint>().filter { it.origin.sheetName != other }.forEach { part -> part.pads.mapTo(elsewhere) { it.net } }
        val lost = board.partsOn(other).first { handle -> (board.items[handle] as Footprint).pads.all { it.net in elsewhere } }
        val less = board.edited { remove(lost) }
        val parts = less.partsOn(sheet)
        assertEquals(14, channelsOf(less).plan(parts)?.targets?.size)
        val plan = assertNotNull(channelsOf(less).plan(parts, allowsMissing = true))
        assertEquals(15 to 10, plan.targets.size to plan.reference.parts.size)
    }

    @Test
    fun partsWithoutSymbolsAreFoundByTheirNets() {
        val bare = board.edited {
            board.items.forEach { handle, item ->
                if (item is Footprint) set(handle, item.copy(origin = item.origin.copy(path = UuidPath())))
            }
        }
        val parts = bare.partsOn(sheet)
        val channels = channelsOf(bare)
        assertEquals(0, channels.plan(parts)?.targets?.size)
        val plan = assertNotNull(channels.plan(parts, allowsMissing = true))
        assertEquals(15 to 9, plan.targets.size to plan.reference.parts.size)
        val seed = parts.first { (bare.items[it] as Footprint).reference.startsWith("IC") }
        val next = channels.selection(listOf(seed)).expanded(toLargest = false)
        assertTrue(next.size > 1)
        val nets = plan.reference.on.nets(seed)
        assertTrue(next.all { part -> plan.reference.on.nets(part).any(nets::contains) })
    }
}
