package dittotrace.board.channels

import dittotrace.board.Board
import dittotrace.board.Conductor
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.Net
import dittotrace.board.PadStack
import dittotrace.board.RepeatOptions
import dittotrace.board.RuleArea
import dittotrace.board.RuleArea.PlacementSource.OfGroup
import dittotrace.board.RuleArea.PlacementSource.Sheet
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneJoin
import dittotrace.board.editing.contents
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.board.moved
import dittotrace.board.withMembers
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.corners
import dittotrace.geometry.subtract
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChannelsTest {
    private fun Zone.covers(p: Point): Boolean = checkNotNull(outline).outline.contains(p)

    private fun Board.zonesIn(area: Zone, name: String): Int = all<Zone>().count { zone ->
        (zone.name == name || zone.name.startsWith("${name}_")) && zone.outline?.let { area.covers(it.outline.box.center) } == true
    }

    /** The channels of [board] with new areas for the [sources]. */
    private fun withAreas(board: Board, vararg sources: RuleArea.PlacementSource): Channels {
        val channels = channelsOf(board)
        return channelsOf(channels.withAreas(channels.sources().filter { it.source in sources }, replacesOld = true))
    }

    private fun PadStack.withoutZones() = copy(shapes = shapes.mapValues { it.value.copy(zoneJoin = ZoneJoin.NONE) })

    private val Channels.own: Board get() = areas.first().on.board

    @Test
    fun sheetsAreRepeatedOnALargeBoard() {
        val board = kicadBoard("vme-wren")
        val channels = channelsOf(board)
        val sources = channels.sources()
        assertEquals(73, sources.size)
        val chosen = sources.filter { it.file == "io_driver.kicad_sch" || it.file == "pp_driver_2x.kicad_sch" }
        val made = channelsOf(channels.withAreas(chosen, replacesOld = true))
        val large = made.areas.filter { "io_drivers_fp" in it.name }
        val small = made.areas.filter { "io_drivers_pp" in it.name }
        assertEquals(16 to 16, large.size to small.size)
        assertEquals(32, made.areas.size)
        assertTrue(large.all { it.parts.size == 31 } && small.all { it.parts.size == 11 })
        for (group in listOf(large, small)) {
            for (own in group) for (other in group) if (own !== other) assertEquals(own.parts.size, made.match(own, other).pairs().size)
        }
        fun area(sheet: String) = made.areaFor("/io_drivers_fp/$sheet/")
        val reference = area("bank3/io78")
        val targets = listOf("bank2/io78", "bank1/io78", "bank0/io01").map(::area)
        val done = made.repeated(reference, targets)
        for (target in targets) {
            val pairs = made.match(reference, target).pairs()
            val ways = pairs.map { (own, other) -> (done.items[other] as Footprint).at - (done.items[own] as Footprint).at }
            assertEquals(1, ways.toSet().size)
        }
    }

    @Test
    fun sheetsHoldThePartsOfThoseBelow() {
        val sources = channelsOf(kicadBoard("vme-wren")).sources().associateBy { it.source.name }
        val leaf = sources.getValue("/io_drivers_fp/bank0/io01/").parts
        val bank = sources.getValue("/io_drivers_fp/bank0/").parts
        val all = sources.getValue("/io_drivers_fp/").parts
        assertEquals(listOf(31, 131, 527), listOf(leaf.size, bank.size, all.size))
        assertTrue(bank.containsAll(leaf) && all.containsAll(bank))
    }

    @Test
    fun textsModelsAndPadsAreCopied() {
        val board = kicadBoard("issue22548/issue22548")
        val handle = board.parts("U1").keys.single()
        val changed = board.edited {
            val part = get(handle) as Footprint
            val pads = part.pads.map { if (it.number == "1") it.copy(maskMargin = 150_000, stack = it.stack.withoutZones()) else it }
            set(handle, part.copy(pads = pads))
        }
        val channels = channelsOf(changed)
        val reference = channels.areas.first { "Untitled Sheet/" in it.name }
        val target = channels.areas.first { "Untitled Sheet1/" in it.name }
        val done = channels.repeated(reference, listOf(target))
        val own = done.part("U1")
        val other = done.part("U2")
        assertEquals(own.models, other.models)
        assertEquals(own.fields.map { it.isVisible }, other.fields.map { it.isVisible })
        val pad = other.pads.first { it.number == "1" }
        assertEquals(ZoneJoin.NONE to 150_000, pad.stack.shape(Layer.FRONT_COPPER).zoneJoin to pad.maskMargin)
        assertEquals(changed.part("U2").pads.map { it.net }, other.pads.map { it.net })
    }

    @Test
    fun viasOfTheReferenceStay() {
        val board = kicadBoard("issue21184/issue21184")
        val channels = channelsOf(board)
        assertEquals(2, channels.areas.size)
        val reference = channels.areas.first { it.name == "Test1" }
        val done = channels.repeated(reference, channels.areas - reference)
        fun vias(of: Board) = of.all<Via>().filter { reference.outline.contains(it.at) }
        assertTrue(vias(board).isNotEmpty())
        assertEquals(vias(board), vias(done))
    }

    @Test
    fun zonesAreCopiedWhereBothAreasHaveTheirLayers() {
        val board = kicadBoard("issue22983/issue22983")
        val options = RepeatOptions(placement = false, routing = false)
        val first = channelsOf(board).run { repeated(areaFor("SourceA"), listOf(areaFor("DestA")), options) }
        val done = channelsOf(first).run { repeated(areaFor("SourceB"), listOf(areaFor("DestB")), options) }
        fun count(of: Board, zone: String, area: String) = of.zonesIn(
            of.all<Zone>().first {
                it.rule?.source?.name == area &&
                    it.rule?.placesFootprints == true
            },
            zone,
        )
        assertEquals(1 to 0, count(board, "MultilayerZoneFrontAndOne", "SourceA") to count(board, "MultilayerZoneFrontAndOne", "DestA"))
        assertEquals(1, count(done, "MultilayerZoneFrontAndOne", "DestA"))
        for (zone in listOf("MultilayerZoneSourceBLayerMismatch", "BottomZoneDontCopyMe")) {
            assertEquals(1 to 0, count(done, zone, "SourceB") to count(done, zone, "DestB"))
        }
    }

    @Test
    fun areasWithTheSamePartsAreRefused() {
        val channels = channelsOf(kicadBoard("issue22318/issue22318"))
        assertEquals(4, channels.areas.size)
        assertEquals(1, channels.areas.map { it.parts }.toSet().size)
        for (other in channels.areas.drop(1)) {
            assertTrue(assertIs<ChannelMatch.Different>(channels.match(channels.areas.first(), other)).reasons.isNotEmpty())
        }
    }

    @Test
    fun oneGroupForAllTakesThePlaceOfThoseInTheReference() {
        val board = kicadBoard("issue22316/issue22316")
        val channels = channelsOf(board)
        assertEquals(4, channels.areas.size)
        val reference = channels.areas.first { it.name == "test 1" }
        val done = channels.repeated(reference, channels.areas - reference, RepeatOptions(groupsItems = true))
        val known = board.all<Group>()
        val new = done.all<Group>().filter { group -> known.none { it.id == group.id } }
        assertTrue(new.none { group -> group.name.isNotEmpty() && known.any { it.name == group.name } })
    }

    /** The third channel ties its strap to the other supply. Both are supplies, as two channels have two pads on each. */
    @Test
    fun suppliesOfOtherChannelsAreLeftOut() {
        fun channel(i: Int, strap: String) = arrayOf(
            part("U$i", "Net-(U$i-OUT)", "GND", source = "TestLib:SOT-23-6"),
            part("R$i", "Net-(U$i-CFG)", strap, source = "TestLib:R_0402"),
        )
        val board = boardOf(*channel(1, "GND"), *channel(2, "GND"), *channel(3, "+3V3"))
        val on = ChannelBoard(factsOf(board))
        val all = (1..3).map { Channel(on, board.parts("U$it", "R$it").keys, Polyline()) }
        val shared = netsInside(all)
        assertIs<ChannelMatch.Same>(match(all[1], all[0], shared))
        assertIs<ChannelMatch.Same>(match(all[1], all[2], shared))
    }

    @Test
    fun netsInTwoAreasAroundTheSamePartsStillCount() {
        val board = boardOf(
            part("U1", "Net-(U1-SIG)", "GND", source = "TestLib:SOT-23-6"),
            part("R1", "Net-(U1-SIG)", "GND"),
            part("U2", "Net-(U2-SIG)", "GND", source = "TestLib:SOT-23-6"),
            part("R2", "Net-(R2-SIG)", "GND"),
        )
        val on = ChannelBoard(factsOf(board))
        val all = listOf("1", "2", "1").map { Channel(on, board.parts("U$it", "R$it").keys, Polyline()) }
        assertIs<ChannelMatch.Different>(match(all[0], all[1], netsInside(all)))
    }

    @Test
    fun sheetsAndGroupsWithOthersInsideAreSources() {
        val sources = channelsOf(kicadBoard("multichannel_nested")).sources()
        fun size(source: RuleArea.PlacementSource) = sources.find { it.source == source }?.parts?.size
        assertEquals(32, size(Sheet("/FirstChannel/")))
        assertEquals(32, size(Sheet("/SecondChannel/")))
        assertEquals(8, size(Sheet("/FirstChannel/Common emitter amplifier/")))
        assertNull(size(Sheet("/")) ?: size(Sheet("")))
        assertEquals(32, size(OfGroup("FirstChannel")))
        assertEquals(32, size(OfGroup("SecondChannel")))
        assertEquals(8, size(OfGroup("Common emitter amplifier1 (/FirstChannel/)")))
    }

    @Test
    fun nestedChannelsMatch() {
        val channels = withAreas(kicadBoard("multichannel_nested"), Sheet("/FirstChannel/"), Sheet("/SecondChannel/"))
        assertEquals(32, channels.match(channels.areaFor("/FirstChannel/"), channels.areaFor("/SecondChannel/")).pairs().size)
    }

    @Test
    fun groupNamesCanHaveWildcardsAndQuotes() {
        val names = mapOf("FirstChannel" to "Channel'*", "SecondChannel" to "Channel'Other")
        val board = kicadBoard("multichannel_nested").let { old ->
            old.edited {
                old.items.forEach { handle, item ->
                    if (item is Group &&
                        item.name in names
                    ) {
                        set(handle, item.copy(name = names.getValue(item.name)))
                    }
                }
            }
        }
        val channels = withAreas(board, OfGroup("Channel'*"))
        val area = channels.areaFor("Channel'*")
        assertEquals(64, area.parts.size)
        assertTrue(area.parts.all { (board.items[it] as Footprint).at in area.outline.box })
    }

    private val nested by lazy { withAreas(kicadBoard("multichannel_nested"), Sheet("/FirstChannel/"), Sheet("/SecondChannel/")) }

    @Test
    fun tuningPatternsAreCopiedWhole() {
        val patterns = nested.areaFor("/FirstChannel/").generators()
        assertTrue(patterns.isNotEmpty())
        val board = nested.own
        val others = nested.areaFor("/SecondChannel/").generators() - patterns
        val bare = channelsOf(board.edited { board.withMembers(others.map { board.items[it].id }).forEach(::remove) })
        assertTrue(bare.areaFor("/SecondChannel/").generators().isEmpty())
        val done = channelsOf(bare.repeated(bare.areaFor("/FirstChannel/"), listOf(bare.areaFor("/SecondChannel/"))))
        val copies = done.areaFor("/SecondChannel/").generators()
        assertEquals(patterns.size, copies.size)
        for (copy in copies) {
            val members = (done.own.items[copy] as Generator).members.map { done.own.items[done.own.handles.getValue(it)] as Track }
            assertTrue(
                members.isNotEmpty() && members.all {
                    "SecondChannel" in done.own.nets.name(it.net) || members.first().net == it.net
                },
            )
        }
    }

    @Test
    fun areasGoAroundTuningPatternsOfTheirGroups() {
        val area = nested.areaFor("/FirstChannel/")
        val groups = area.parts.flatMapTo(HashSet()) { area.on.groupsAround(it) }
        val patterns = groups.flatMapTo(HashSet()) { area.on.contents(it) }.filter { nested.own.items[it] is Generator }
        assertTrue(patterns.isNotEmpty())
        for (pattern in patterns) assertTrue(checkNotNull(area.on.box(pattern)).corners().all { area.outline.contains(it) })
    }

    @Test
    fun zonesInGroupsAreCopied() {
        val board = nested.own
        fun zones(of: Board, area: Channel) = of.all<Zone>().filter { zone ->
            zone.rule == null && zone.outline?.let { area.outline.contains(it.outline.box.center) } == true
        }
        val first = nested.areaFor("/FirstChannel/")
        val second = nested.areaFor("/SecondChannel/")
        assertTrue(zones(board, first).isNotEmpty())
        val old = zones(board, second).map { board.handles.getValue(it.id) }
        val bare = channelsOf(board.edited { old.forEach(::remove) })
        val done = channelsOf(bare.repeated(bare.areaFor("/FirstChannel/"), listOf(bare.areaFor("/SecondChannel/"))))
        assertEquals(zones(board, first).size, zones(done.own, done.areaFor("/SecondChannel/")).size)
    }

    @Test
    fun areasGoAroundLooseTracksOfTheChannel() {
        val sheet = "/ChannelA/"
        val board = boardOf(part("R1", "N1", sheet = sheet), part("R2", "N1", at = "10 0", sheet = sheet), track("0 0", "5 30", "N1"))
        val area = withAreas(board, Sheet(sheet)).areas.single()
        assertEquals("auto-placement-area-/ChannelA/", area.name)
        assertTrue(area.outline.contains(mm(2.5, 15.0)))
    }

    @Test
    fun areasGoAroundTheRoutingBetweenTheirPartsOnly() {
        val board = kicadBoard("issue26109/issue26109")
        val sheet = Sheet("/Channel 1/")
        val channels = withAreas(board, sheet)
        val area = channels.areaFor("/Channel 1/")
        assertFalse(area.outline.contains(mm(116.5, 99.3)) || area.outline.contains(mm(109.3, 105.2)))
        val outline = PolygonSet(mutableListOf(Polygon(area.outline)))
        val own = board.all<Conductor>().filter { board.nets.name(it.net) == "/Channel 1/MID" || (it as? Via)?.at == mm(114.4, 101.0) }
        assertTrue(own.size > 1 && own.any { it is Via && it.at == mm(114.4, 101.0) })
        for (item in own) {
            val box = checkNotNull(area.on.box(board.handles.getValue(item.id)))
            val left = PolygonSet(mutableListOf(Polygon(Polyline(box.corners(), closed = true))))
            left.subtract(outline)
            assertTrue(left.polygons.isEmpty())
        }
        assertFalse(
            withAreas(board, OfGroup("R4 outer")).areas.first {
                it.area != null && it.name.endsWith("R4 outer")
            }.outline.contains(mm(116.9, 103.0)),
        )
        val again = withAreas(channels.own, sheet)
        assertEquals(area.outline.points, again.areaFor("/Channel 1/").outline.points)
        assertEquals(channels.areas.size, again.areas.size)
    }

    private fun Board.deepParts(group: String): Set<Uuid> =
        withMembers(listOf(group(group).id)).map { items[it] }.filterIsInstance<Footprint>().mapTo(HashSet()) { it.id }

    @Test
    fun partsStayInTheGroupOfTheirChannel() {
        val nested = kicadBoard("multichannel_nested")
        val flat = nested.edited {
            for ((from, to) in listOf("FirstChannel" to "ChanA", "SecondChannel" to "ChanB")) {
                val ids = nested.deepParts(from)
                nested.items.forEach { handle, item -> if (item is Group) set(handle, item.copy(members = item.members - ids)) }
                add(Group(idOf(to), to, ids.toList()))
            }
        }
        for (groupsItems in listOf(false, true)) {
            val channels = withAreas(flat, OfGroup("ChanA"), OfGroup("ChanB"))
            val done = channels.repeated(
                channels.areaFor("ChanA"),
                listOf(channels.areaFor("ChanB")),
                RepeatOptions(groupsItems = groupsItems),
            )
            assertEquals(flat.deepParts("ChanA"), done.deepParts("ChanA"))
            assertEquals(flat.deepParts("ChanB"), done.deepParts("ChanB"))
        }
    }

    @Test
    fun partsStayInTheInnerGroupsOfTheirChannel() {
        val channels = withAreas(kicadBoard("multichannel_nested"), OfGroup("FirstChannel"), OfGroup("SecondChannel"))
        val done = channels.repeated(channels.areaFor("FirstChannel"), listOf(channels.areaFor("SecondChannel")))
        val group = done.group("SecondChannel")
        assertTrue(group.members.none { done.items[done.handles.getValue(it)] is Footprint })
        fun conductors(of: String) = done.withMembers(listOf(done.group(of).id)).count { done.items[it] is Conductor }
        assertTrue(conductors("FirstChannel") > 0)
        assertEquals(conductors("FirstChannel"), conductors("SecondChannel"))
    }

    private fun Board.linkOf(area: Int): Uuid? = (items[area] as Zone).rule?.repetition?.link

    private fun Board.withMoved(handle: Int, way: Point): Board = edited { set(handle, checkNotNull(get(handle)).moved(way)) }

    @Test
    fun linkedAreasFollowEachOther() {
        val start = channelsOf(kicadBoard("issue22548/issue22548"))
        val reference = start.areaFor("/Untitled Sheet/")
        val source = checkNotNull(reference.area)
        val linked = start.repeated(reference, start.areas - reference, isLinked = true)
        val areas = start.areas.mapNotNull { it.area }
        assertEquals(4, areas.size)
        assertEquals(1, areas.map { assertNotNull(linked.linkOf(it)) }.toSet().size)
        val (first, second, third) = areas - source
        fun part(area: Int) = start.area(area)!!.parts.single()
        fun Board.place(area: Int) = (items[part(area)] as Footprint).at

        // A second area for the same part keeps that from being changed.
        val twin = linked.edited { add((get(first) as Zone).copy(id = idOf("twin"))) }
        val way = mm(1.0, 2.0)
        val moved = twin.withMoved(part(source), way)
        val update = channelsOf(moved).withLinkedUpdated(source)
        val updated = assertNotNull(update.board)
        assertTrue(first in update.problems)
        assertEquals(moved.place(first), updated.place(first))
        assertEquals(moved.place(third) + way, updated.place(third))

        val back = Point.ZERO - mm(0.5, 1.0)
        val fromThird = assertNotNull(channelsOf(updated.withMoved(part(third), back)).withLinkedUpdated(third).board)
        assertEquals(linked.place(source) + way + back, fromThird.place(source))

        val old = linked.linkOf(source)
        val pair = channelsOf(linked).run { repeated(area(source)!!, listOf(area(first)!!), isLinked = true) }
        assertEquals(pair.linkOf(source), pair.linkOf(first))
        assertNotEquals(old, pair.linkOf(source))
        assertEquals(listOf(old, old), listOf(pair.linkOf(second), pair.linkOf(third)))
        val loaded = readBoard(writeBoard(pair)).value
        for (area in areas) {
            val zone = pair.items[area] as Zone
            assertEquals(zone.rule?.repetition, loaded.all<Zone>().single { it.id == zone.id }.rule?.repetition)
        }
        val unlinked = pair.withUnlinked(listOf(second))
        assertEquals(listOf(null, null), listOf(unlinked.linkOf(second), unlinked.linkOf(third)))
        assertEquals(pair.linkOf(source), unlinked.linkOf(source))
    }
}
