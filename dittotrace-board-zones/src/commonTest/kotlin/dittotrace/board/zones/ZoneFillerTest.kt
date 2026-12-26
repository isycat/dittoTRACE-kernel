package dittotrace.board.zones

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.Zone
import dittotrace.board.ZoneJoin
import dittotrace.board.ZoneStyle
import dittotrace.board.changeTo
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.view.BoardOutline
import dittotrace.board.view.PadItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Contact
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.collides
import dittotrace.geometry.contentHash
import dittotrace.geometry.corners
import dittotrace.geometry.deflate
import dittotrace.geometry.exclude
import dittotrace.geometry.forgetArcs
import dittotrace.geometry.inflate
import dittotrace.geometry.intersect
import dittotrace.geometry.rotated
import dittotrace.geometry.subtract
import dittotrace.geometry.unite
import dittotrace.model.Document
import dittotrace.model.Layer
import dittotrace.work.StopSign
import dittotrace.work.Stopped
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private val FRONT = Layer.FRONT_COPPER
private val THIRD_INNER = Layer.ofFileName("In3.Cu")

private fun PolygonSet.grown(by: Int) = copy().also { it.inflate(by, CornerStyle.ROUNDED, FINE) }

private fun ZoneItem.plainOutline() = outline.copy().also { it.forgetArcs() }

private fun unionOf(sets: List<PolygonSet>) = PolygonSet().also { all -> sets.forEach(all::unite) }

/** Fills boards of KiCad's tests. */
class ZoneFillerTest {
    @Test
    fun aNotchDoesNotPartAZone() {
        val filled = Filled(kicadBook("notched_zones"))
        assertEquals(2, unionOf(filled.copper.map { it.fill() }).outlineCount)
    }

    @Test
    fun zonesOfOtherNetsNeverTouchPads() {
        for (book in listOf(kicadBook("issue19956/issue19956", "pro"), kicadBook("issue23123_minimal"))) {
            val filled = Filled(book)
            var count = 0
            filled.forEachFill { zone, layer, fill ->
                for (pad in filled.pads) {
                    if (layer !in pad.layers || pad.net == zone.net) continue
                    assertFalse(pad.placed.shape(layer).collides(fill), "pad ${pad.item.number}")
                    count++
                }
            }
            assertTrue(count > 0)
        }
    }

    @Test
    fun aZoneTakesTheSpaceOfIslandsThatWereRemoved() {
        val filled = Filled(kicadBook("issue21746/issue21746", "pro"))
        val ofBoard = BoardOutline.of(filled.board).area.area
        assertTrue(filled.zone("GND").let { zone -> zone.layers.sumOf { zone.fill(it).area } } >= ofBoard / 4)
    }

    @Test
    fun viasKeepRingsOnlyWhereAZoneReachesThem() {
        val filled = Filled(kicadBook("issue22010/issue22010", "pro", "dru"))
        val inner = listOf("In1.Cu", "In2.Cu").map { Layer.ofFileName(it) }
        var count = 0
        for (via in filled.vias) {
            if (!via.item.stack.isRingOptional(inner[0])) continue
            count++
            if (inner.none { filled.connectivity.hasRing(via.key, it) }) continue
            val reach = (via.item.stack.drill?.size?.x ?: 0) / 2
            assertTrue(filled.copper.any { zone -> zone.net == via.net && inner.any { zone.fill(it).contains(via.item.at, reach) } })
        }
        assertTrue(count > 0)
    }

    @Test
    fun ringsOfViasDoNotTouchZonesOfOtherNets() {
        val filled = Filled(kicadBook("issue12964/issue12964", "pro"))
        for (via in filled.vias) {
            filled.forEachFill { zone, layer, fill ->
                if (zone.net != via.net && layer in via.layers && filled.connectivity.hasRing(via.key, layer)) {
                    assertFalse(fill.contains(via.item.at, via.item.width(layer) / 2))
                }
            }
        }
    }

    @Test
    fun spokesReachTheLinesOfAWideHatch() {
        val filled = Filled(kicadBook("hatch_thermal_connectivity/hatch_thermal_connectivity"))
        assertEquals(0, filled.gapCount())
    }

    @Test
    fun aShallowArcInTheEdgeDoesNotSpoilAFill() {
        val filled = Filled(kicadBook("issue22475/issue22475"))
        val layer = Layer.ofFileName("In1.Cu")
        val zone = filled.zone("GND", layer)
        assertEquals(1, zone.fill(layer).outlineCount)
        assertTrue(zone.fill(layer).area >= zone.outline.area * 0.9)
    }

    @Test
    fun noFillGetsIntoAreasThatForbidThem() {
        val filled = Filled(kicadBook("issue22809/issue22809", "pro"))
        val areas = filled.areas.filter { it.item.rule?.forbidsFills == true }
        assertTrue(areas.isNotEmpty())
        filled.forEachFill { _, layer, fill ->
            for (area in areas) {
                if (layer in area.layers) {
                    val both = area.plainOutline().also { it.intersect(fill) }
                    assertTrue(both.area <= 1e6)
                }
            }
        }
    }

    @Test
    fun padsInAZoneOfTheirNetKeepTheirRings() {
        val books = listOf(
            kicadBook("issue22826/issue22826") to listOf("In2.Cu"),
            kicadBook("issue24865/issue24865", "pro") to listOf("In1.Cu", "In2.Cu"),
        )
        for ((book, layers) in books) {
            val filled = Filled(book)
            fun isInOwnZone(pad: PadItem, layer: Layer): Boolean {
                val hasOptionalRing = pad.hole != null && layer in pad.layers && pad.item.stack.isRingOptional(layer)
                return hasOptionalRing &&
                    filled.copper.any { it.net == pad.net && layer in it.layers && it.outline.contains(pad.placed.at) }
            }
            val inZones = filled.pads.flatMap { pad ->
                layers.map { pad to Layer.ofFileName(it) }
            }.filter { (pad, layer) -> isInOwnZone(pad, layer) }
            for ((pad, layer) in inZones) assertTrue(filled.connectivity.hasRing(pad.key, layer), "${pad.item.number} ${layer.fileName}")
            assertTrue(inZones.isNotEmpty())
        }
    }

    @Test
    fun rulesCanAskForOtherGapsOnEachLayer() {
        val filled = Filled(kicadBook("issue23339_zone_layer_rules", "pro", "dru"))
        val high = filled.zone("HV_NET")
        val low = filled.zone("LV_NET")
        for ((name, gap) in listOf("F.Cu" to 4_600_000, "In1.Cu" to 2_300_000)) {
            val layer = Layer.ofFileName(name)
            assertEquals(gap, filled.judge.verdict(ConstraintKind.CLEARANCE, high, low, layer).least)
            val fills = listOf(high, low).map { it.fill(layer) }
            assertTrue(fills.none { it.isEmpty() } && !fills[0].collides(fills[1], gap))
        }
    }

    @Test
    fun nothingNarrowIsLeftBesideOtherZones() {
        for (name in listOf("issue23332_min_width/issue23332_min_width", "issue23418/testing", "issue23418_diffnet/testing")) {
            Filled(kicadBook(name)).checkWidths()
        }
    }

    @Test
    fun spokesEndInCopper() {
        val filled = Filled(kicadBook("issue23535_minimal/issue23535_minimal", "pro"))
        val fill = filled.zone("GND").fill()
        assertFalse(fill.contains(Point(7_400_000, 5 * MM)))
        assertTrue(fill.contains(Point(5_600_000, 5 * MM)))
    }

    @Test
    fun spokesComeBackWhereAnIslandWasRemoved() {
        val filled = Filled(kicadBook("issue24175/issue24175"))
        val pad = filled.pads.single { it.footprint?.reference == "J1" && it.item.number == "1" }
        val strips = PolygonSet()
        repeat(4) { i ->
            val line = Polyline(Box(450_000, -10_000, 800_000, 10_000).corners(), closed = true)
            val angle = pad.placed.angle + pad.item.stack.shape(THIRD_INNER).spokeAngle + Angle.QUARTER * i.toDouble()
            strips.addOutline(line.rotated(angle, Point.ZERO).moved(pad.placed.at))
        }
        val fills = filled.zones.filter {
            filled.netOf(it) == "GND"
        }.flatMap { it.item.fills[THIRD_INNER]?.pieces.orEmpty().map { piece -> piece.area } }
        assertTrue(fills.any { piece -> strips.copy().also { it.subtract(piece) }.isEmpty() })
        val drill = pad.placed.holeArea(0, 1000, ErrorSide.INSIDE)
        drill.intersect(unionOf(fills))
        assertTrue(drill.isEmpty())
    }

    @Test
    fun aFillGetsAsCloseToAnAreaAsItDidBefore() {
        val book = kicadBook("issue23515/issue23515", "pro")
        val before = book.facts.zones.filter { !it.isRuleArea }.sumOf { zone -> zone.layers.sumOf { zone.fill(it).area } }
        val filled = Filled(book)
        assertTrue(before > 0)
        assertTrue(filled.copper.sumOf { zone -> zone.layers.sumOf { zone.fill(it).area } } > before * 0.99999)
    }

    @Test
    fun removedIslandsMakeRoomForOthersInTurn() {
        val filled = Filled(kicadBook("zone_refill_cascading_islands"))
        for (name in listOf("hi3", "hi5", "hi7")) assertEquals(2, filled.named(name).fill().outlineCount, name)
        for (name in listOf("lo1", "lo2", "lo3", "lo4", "lo5", "lo6", "hi2", "hi4", "hi6")) {
            assertEquals(1, filled.named(name).fill().outlineCount, name)
        }
    }

    @Test
    fun aFillThatNeverSettlesIsToldAndEnds() {
        assertFalse(Filled(kicadBook("zone_refill_convergence_limit")).result.settled)
        assertTrue(Filled(kicadBook("zone_refill_cascading_islands")).result.settled)
    }

    @Test
    fun thievingCopperIsOnBothSidesOfATrack() {
        val zone = Filled(kicadBook("zone_thieving_track_bisection")).zones.single { it.item.style.mode == ZoneStyle.Mode.THIEVING }
        val fill = zone.fill()
        assertTrue(fill.outlineCount >= 2 && fill.cornerCount > 200)
        assertTrue(fill.box.left < zone.outline.box.left + 2 * MM && fill.box.right > zone.outline.box.right - 2 * MM)
    }

    @Test
    fun zonesOfOneNetAndPriorityBothKeepWhatTheyShare() {
        val filled = Filled(kicadBook("zone_refill_equal_priority"))
        val (a, b) = listOf("Equal A", "Equal B").map(filled::named)
        val trigger = filled.named("Refill trigger")
        assertTrue(a.net == b.net && a.net == trigger.net && a.item.priority == b.item.priority && trigger.item.priority > a.item.priority)
        for (zone in listOf(a, b)) assertTrue(zone.fill().contains(Point(68 * MM, 55 * MM)), zone.item.name)
    }

    @Test
    fun inkInPiecesStaysWhole() {
        val book = kicadBook("issue24089/issue24089")
        fun pieces(zones: List<ZoneItem>) = zones.sumOf { zone -> zone.layers.sumOf { zone.fill(it).outlineCount } }
        val before = pieces(book.facts.zones.filter { !it.isRuleArea })
        assertTrue(before >= 3)
        assertEquals(before, pieces(Filled(book).copper))
    }

    @Test
    fun someZonesCanBeFilledAlone() {
        val book = kicadBook("issue24643/issue24643")
        val wanted = book.facts.zones.filter { !it.isRuleArea && Layer.BACK_COPPER in it.layers && !it.item.isFilled }.map { it.key }
        assertTrue(wanted.isNotEmpty())
        val board = ZoneFiller(book).fill { it.key in wanted }.board
        for (zone in book.facts.zones) {
            val after = board.items[zone.key.handle] as Zone
            if (zone.key in wanted) assertTrue(after.isFilled) else assertEquals(zone.item, after)
        }
    }

    @Test
    fun zonesOfOneNetMeetAroundAThirdZone() {
        val filled = Filled(kicadBook("issue23790/issue23790"))
        val zones = filled.copper.filter { it.net > 0 && FRONT in it.layers }
        var count = 0
        for ((i, a) in zones.withIndex()) {
            for (b in zones.drop(i + 1).filter { it.net == a.net }) {
                val shared = filled.sharedByOnly(a, b)
                if (shared.isEmpty()) continue
                shared.subtract(unionOf(zones.filter { it.net == a.net }.map { it.fill() }))
                assertTrue(shared.area < SQUARE_MM / 100)
                count++
            }
        }
        assertTrue(count >= 2)
    }

    /** What [a] and [b] share, but for narrow parts and what other zones take of it. */
    private fun Filled.sharedByOnly(a: ZoneItem, b: ZoneItem): PolygonSet {
        val shared = a.outline.copy().also { it.intersect(b.outline) }
        for (other in zones.filter { FRONT in it.layers }) {
            if (other.item.rule?.forbidsFills == true) shared.subtract(other.outline)
            val goesFirst = other.item.priority > maxOf(a.item.priority, b.item.priority)
            if (!other.isRuleArea && other.net != a.net && goesFirst) shared.subtract(other.fill().grown(600_000))
        }
        shared.deflate(50_000, CornerStyle.CHAMFERED, FINE)
        return shared
    }

    @Test
    fun aSolidZoneDoesNotFillTheHolesOfAHatchedOne() {
        val filled = Filled(kicadBook("issue24935/issue24935"))
        val hatched = filled.zones.single { it.item.style.mode == ZoneStyle.Mode.HATCH }
        val solid = filled.zones.single { it !== hatched }
        assertTrue(hatched.item.priority > solid.item.priority && hatched.net == solid.net)
        assertTrue(hatched.fill().area < 0.8 * hatched.outline.area)
        val inner = hatched.outline.copy().also { it.deflate(50_000, CornerStyle.CHAMFERED, FINE) }
        inner.intersect(solid.fill())
        assertTrue(solid.fill().isNotEmpty() && inner.area < SQUARE_MM / 100)
    }

    @Test
    fun aHatchHasABorderAroundOtherZones() {
        val filled = Filled(kicadBook("issue24758/issue24758"))
        var count = 0
        for (hatched in filled.copper.filter { it.item.style.mode == ZoneStyle.Mode.HATCH && it.fill().isNotEmpty() }) {
            for (other in filled.copper.filter { FRONT in it.layers && it.item.priority > hatched.item.priority }) {
                val shared = other.plainOutline().also { it.intersect(hatched.plainOutline()) }
                val border = shared.grown(350_000)
                border.subtract(shared.grown(200_000))
                border.intersect(hatched.plainOutline())
                if (shared.area < 1e10 || border.area <= 0) continue
                val covered = border.copy().also { it.intersect(hatched.fill()) }
                assertTrue(covered.area >= border.area * 0.85, "${hatched.item.name} ${other.item.name}")
                count++
            }
        }
        assertTrue(count >= 3)
    }

    @Test
    fun everyRunGivesTheSame() {
        val book = kicadBook("issue24758/issue24758")
        val fills = List(4) { Filled(book).copper.map { zone -> zone.layers.map { zone.fill(it).contentHash() } } }
        assertTrue(fills[0].isNotEmpty())
        for (other in fills.drop(1)) assertContentEquals(fills[0], other)
    }

    @Test
    fun aNarrowNeckIsWidenedAndNotCut() {
        val book = kicadBook("issue24835/issue24835-min")
        val least = book.settings.least.copy(connection = 101_600)
        val filled = Filled(dittotrace.board.rules.RuleBook(book.facts, book.settings.copy(least = least), book.userRules))
        val near = Box.ofCenter(Point(104_220_616, 103_646_866), 400_000, 400_000)
        for (layer in listOf("In1.Cu", "In4.Cu").map { Layer.ofFileName(it) }) {
            val areas = filled.copper.filter {
                layer in it.layers
            }.map { zone -> PolygonSet(near).also { it.intersect(zone.fill(layer)) }.area }
            assertTrue(areas.max() > SQUARE_MM / 20, layer.fileName)
        }
    }

    @Test
    fun aPadCanAskForSpokesInAZoneWithout() {
        var place: Pair<PadItem, Layer>? = null
        val plain = kicadBook("issue24865/issue24865", "pro") { board ->
            board.withZones { if (it.rule == null) it.copy(style = it.style.copy(padJoin = ZoneJoin.SOLID)) else it }
        }
        val zones = plain.facts.zones.filter { !it.isRuleArea }
        plain.facts.view.forEach { pad ->
            if (place != null || pad !is PadItem) return@forEach
            val zone = zones.firstOrNull { it.net == pad.net && it.layers.intersects(pad.layers) && it.outline.contains(pad.placed.at) }
            if (zone != null) place = pad to (zone.layers and pad.layers).first()
        }
        val (pad, layer) = checkNotNull(place)
        val book = kicadBook("issue24865/issue24865", "pro") { _ ->
            plain.facts.board.edited {
                val footprint = plain.facts.board.items[pad.key.handle] as Footprint
                val spoked = pad.item.copy(stack = pad.item.stack.withShapes { it.copy(zoneJoin = ZoneJoin.SPOKES) })
                set(pad.key.handle, footprint.copy(pads = footprint.pads.map { if (it === pad.item) spoked else it }))
            }
        }
        val filled = Filled(book)
        assertTrue(filled.copper.any { it.net == pad.net && layer in it.layers && pad.placed.shape(layer).collides(it.fill(layer)) })
    }

    @Test
    fun zonesOfOneNetThatTouchLeaveNoNotch() {
        val filled = Filled(kicadBook("issue23790/touching_zones", "pro"))
        val rails = filled.zones.filter { filled.netOf(it) == "gate_drv_rail" }
        assertEquals(2, rails.size)
        val seam = unionOf(rails.map { it.outline })
        for (rail in rails) seam.intersect(rail.outline.grown(rails[0].item.style.minWidth))
        for (rail in rails) seam.subtract(rail.fill())
        assertTrue(seam.area < SQUARE_MM / 100)
    }

    @Test
    fun connectionsStayRightAfterSomeZonesWereFilled() {
        val book = kicadBook("issue22267", "pro")
        val before = book.facts.connectivity.value
        assertTrue(gapCount(before) > 0)
        val first = book.facts.zones.first { !it.isRuleArea }
        val board = ZoneFiller(book).fill { it === first }.board
        assertEquals(gapCount(Connectivity.of(board)), gapCount(before.after(board)))
    }

    @Test
    fun padsOnTopOfEachOtherEachKeepTheirSpace() {
        val filled = Filled(kicadBook("stacked_pad_clearance/bb-ch340t"))
        val stacked = filled.pads.filter { pad ->
            filled.pads.any {
                it !== pad && it.footprint === pad.footprint &&
                    it.placed.at == pad.placed.at
            }
        }
        var count = 0
        filled.forEachFill { zone, layer, fill ->
            for (pad in stacked) {
                if (layer !in pad.layers || pad.net == zone.net || zone.net == 0) continue
                val asked = filled.judge.verdict(ConstraintKind.CLEARANCE, pad, zone, layer).least
                val contact = Contact()
                if (pad.placed.shape(layer).collides(fill, asked, contact)) assertTrue(contact.distance >= asked - 6000)
                count++
            }
        }
        assertTrue(count > 0)
    }

    @Test
    fun zonesWithOneIdAreBothFilled() {
        val filled = Filled(kicadBook("issue26055/issue26055"))
        assertEquals(1, filled.zones.map { it.item.id }.distinct().size)
        assertEquals(2, filled.zones.count { it.fill().isNotEmpty() })
        val (a, b) = filled.zones
        assertNotEquals(a.isBefore(b), b.isBefore(a))
    }

    @Test
    fun aFillCanBeStopped() {
        var asked = 0
        val book = kicadBook("issue24758/issue24758")
        assertFailsWith<Stopped> { ZoneFiller(book, StopSign { ++asked > 3 }).fill() }
    }

    @Test
    fun aFillTellsHowFarItIs() {
        val heard = Heard()
        ZoneFiller(kicadBook("issue24758/issue24758"), progress = heard).fill()
        heard.assertWhole(3)
    }

    @Test
    fun aFillIsAStepThatCanBeUndone() {
        val book = kicadBook("issue24758/issue24758")
        val document = Document(book.facts.board)
        val filled = ZoneFiller(book).fill().board
        document.run(document.current.changeTo(filled, "Fill All Zones"))
        assertEquals(filled.all<Zone>().map { it.fills }, document.current.all<Zone>().map { it.fills })
        document.undo()
        assertEquals(book.facts.board, document.current)
    }
}
