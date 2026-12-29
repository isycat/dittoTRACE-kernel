package dittotrace.board.rules

import dittotrace.board.Via
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.model.Layer
import dittotrace.model.Severity
import dittotrace.nets.NetClass
import dittotrace.nets.NetClasses
import dittotrace.nets.NetPattern
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ITEMS = """(net 1 "A") (net 2 "B") (net 3 "USB_P") (net 4 "USB_N")
    (segment (start 0 0) (end 5 0) (width 0.2) (layer "F.Cu") (net 1) (uuid "00000000-0000-4000-8000-000000000001"))
    (segment (start 0 1) (end 5 1) (width 0.2) (layer "F.Cu") (net 2) (uuid "00000000-0000-4000-8000-000000000002"))
    (segment (start 0 2) (end 5 2) (width 0.2) (layer "F.Cu") (net 3) (uuid "00000000-0000-4000-8000-000000000003"))
    (segment (start 0 3) (end 5 3) (width 0.2) (layer "F.Cu") (net 4) (uuid "00000000-0000-4000-8000-000000000004"))
    (via (at 20 20) (size 0.6) (drill 0.3) (layers "F.Cu" "B.Cu") (net 1) (uuid "00000000-0000-4000-8000-000000000005"))
    (via micro (at 30 20) (size 0.3) (drill 0.1) (layers "F.Cu" "In1.Cu") (net 1) (uuid "00000000-0000-4000-8000-000000000006"))
    (footprint "P" (layer "F.Cu") (at 10 10) (uuid "00000000-0000-4000-8000-000000000007") (property "Reference" "R1" (at 0 0) (layer "F.Fab"))
      (pad "1" smd rect (at 0 0) (size 1 1) (layers "F.Cu") (net 1 "A") (uuid "00000000-0000-4000-8000-000000000008") %PAD)
      (pad "2" smd rect (at 2 0) (size 1 1) (layers "F.Cu") (net 2 "B") (uuid "00000000-0000-4000-8000-000000000009")))
    (zone (net 0) (net_name "") (layer "F.Cu") (uuid "00000000-0000-4000-8000-00000000000a") (name "no vias") (hatch edge 0.5)
      (connect_pads (clearance 0)) (min_thickness 0.25) (keepout (tracks allowed) (vias not_allowed) (pads allowed) (copperpour allowed)
      (footprints allowed)) (fill (thermal_gap 0.5) (thermal_bridge_width 0.5))
      (polygon (pts (xy 15 15) (xy 25 15) (xy 25 25) (xy 15 25))))"""

private class Judged(rules: String = "", settings: RuleSettings = RuleSettings(), pad: String = "") {
    private val classes = NetClasses(
        NetClass("Default", clearance = 200_000, trackWidth = 250_000),
        listOf(
            NetClass("Wide", priority = 0, clearance = 400_000, trackWidth = 500_000),
            NetClass("Pair", priority = 1, clearance = 300_000, pairWidth = 150_000, pairGap = 120_000),
        ).associateBy { it.name },
        patterns = listOf(NetPattern("B", "Wide"), NetPattern("USB*", "Pair")),
    )
    val asked = Asked(facts(board(ITEMS.replace("%PAD", pad)), classes))
    val file = RuleFile.read(rules, asked.facts::layers)
    val book = RuleBook(asked.facts, settings, file.rules)
    private val judge = Judge(book)
    private val tracks = asked.items.filterIsInstance<TrackItem>()
    val vias = asked.items.filterIsInstance<ViaItem>()
    val pads = asked.items.filterIsInstance<PadItem>()
    val a = tracks[0]
    val b = tracks[1]
    val positive = tracks[2]
    val negative = tracks[3]

    fun ask(kind: ConstraintKind, a: PlacedItem, b: PlacedItem? = null) = judge.verdict(kind, a, b, Layer.FRONT_COPPER)

    fun why(a: PlacedItem, b: PlacedItem? = null) = judge.explain(ConstraintKind.CLEARANCE, a, b, Layer.FRONT_COPPER)

    fun failed(item: PlacedItem) = buildList { judge.forEachFailedAssertion(item) { rule, _, _ -> add(rule.name) } }
}

class JudgeTest {
    @Test
    fun theWiderClearanceOfTwoClassesHolds() = with(Judged()) {
        assertEquals(400_000, ask(ConstraintKind.CLEARANCE, a, b).least)
        assertEquals("netclass 'Wide'", ask(ConstraintKind.CLEARANCE, b, a).title)
        assertEquals(200_000, ask(ConstraintKind.CLEARANCE, a, vias[0]).least)
    }

    @Test
    fun theBoardSaysTheLeastAndTheClassWhatIsWanted() = with(Judged()) {
        val width = ask(ConstraintKind.TRACK_WIDTH, b)
        assertEquals(200_000, width.least)
        assertEquals(500_000, width.wanted)
        assertEquals("board setup constraints", ask(ConstraintKind.VIA_DIAMETER, vias[0]).title)
        assertEquals(200_000, ask(ConstraintKind.VIA_DIAMETER, vias[1]).least)
    }

    @Test
    fun theTwoTracksOfAPairMayBeAsCloseAsTheirGap() = with(Judged()) {
        assertEquals(120_000, ask(ConstraintKind.CLEARANCE, positive, negative).least)
        assertEquals(300_000, ask(ConstraintKind.CLEARANCE, positive, a).least)
        val gap = ask(ConstraintKind.PAIR_GAP, positive, negative)
        assertEquals(120_000, gap.wanted)
    }

    @Test
    fun theBoardMinimumHoldsWhereClassesAskForLess() = with(Judged(settings = RuleSettings(LeastSizes(clearance = 350_000)))) {
        assertEquals(350_000, ask(ConstraintKind.CLEARANCE, a, vias[0]).least)
        assertEquals(400_000, ask(ConstraintKind.CLEARANCE, a, b).least)
    }

    @Test
    fun theLastRuleOfTheUserThatHoldsWins() {
        val rules = """(version 1)
            (rule all (constraint clearance (min 1mm)))
            (rule vias (severity warning) (constraint clearance (min 0.1mm)) (condition "A.Type == 'Via'"))"""
        with(Judged(rules)) {
            assertEquals(1 * MM, ask(ConstraintKind.CLEARANCE, a, b).least)
            val withVia = ask(ConstraintKind.CLEARANCE, a, vias[0])
            assertEquals(100_000, withVia.least)
            assertEquals(Severity.WARNING, withVia.severity)
        }
    }

    @Test
    fun aChangeReachesOthersOnlyWhereRulesAskForItsKind() {
        fun reaches(condition: String, changed: PlacedItem, isByNet: Boolean = false): Boolean {
            val rules = "(version 1) (rule r (constraint track_width (min 1mm)) (condition \"$condition\"))"
            return Judged(rules).book.canChangeOthers(ConstraintKind.TRACK_WIDTH, listOf(changed), isByNet)
        }
        val judged = Judged()
        val zone = judged.asked.item(ItemKind.ZONE)
        val part = judged.asked.item(ItemKind.FOOTPRINT)
        assertEquals(listOf(true, false), listOf(zone, part).map { reaches("A.intersectsArea('no vias')", it) })
        assertEquals(listOf(false, true), listOf(zone, part).map { reaches("A.insideCourtyard('R1')", it) })
        assertEquals(listOf(true, false), listOf(false, true).map { reaches("A.fromTo('R1-1', 'R1-2')", part, isByNet = it) })
        assertTrue(reaches("A.memberOfGroup('g')", judged.a) && reaches("A.insideCourtyard('\${CLASS:x}')", judged.a))
        assertTrue(!reaches("A.NetClass == 'Wide' && A.memberOfFootprint('R1')", part))
    }

    @Test
    fun aRuleThatSetsOneLimitLeavesTheOthersToOlderRules() {
        val rules = "(version 1) (rule most (constraint track_width (max 2mm)))"
        with(Judged(rules)) {
            val width = ask(ConstraintKind.TRACK_WIDTH, b)
            assertEquals(listOf(200_000, 500_000, 2 * MM), listOf(width.least, width.wanted, width.most))
            assertEquals("most", width.mostRule?.name)
        }
    }

    @Test
    fun aPadWithItsOwnClearanceBeatsAllRules() {
        with(Judged("(version 1) (rule all (constraint clearance (min 1mm)))", pad = "(clearance 0.05)")) {
            assertEquals(50_000, ask(ConstraintKind.CLEARANCE, pads[0], b).least)
            assertEquals("pad", ask(ConstraintKind.CLEARANCE, b, pads[0]).title)
            assertEquals(1 * MM, ask(ConstraintKind.CLEARANCE, pads[1], a).least)
        }
    }

    @Test
    fun keepoutAreasBanOnlyWhatIsInThem() = with(Judged()) {
        assertTrue(Banned.THROUGH_VIA in ask(ConstraintKind.DISALLOW, vias[0]).constraint?.banned.orEmpty())
        assertEquals("keepout area 'no vias'", ask(ConstraintKind.DISALLOW, vias[0]).title)
        assertTrue(ask(ConstraintKind.DISALLOW, vias[1]).isEmpty)
        assertTrue(ask(ConstraintKind.DISALLOW, a).isEmpty)
    }

    @Test
    fun assertionsReportTheItemsTheyFailFor() {
        val rules = """(version 1)
            (rule narrow (constraint assertion "A.Width < 0.1mm") (condition "A.NetName == '/A' || A.NetName == 'A'"))"""
        with(Judged(rules)) {
            assertEquals(listOf("narrow"), failed(a))
            assertEquals(emptyList(), failed(b))
        }
    }

    @Test
    fun theBookKnowsItsWidestValue() {
        val rules = "(version 1) (rule far (constraint physical_hole_clearance (min 4mm)))"
        val asked = Judged(rules)
        val book = RuleBook(asked.asked.facts, userRules = asked.file.rules)
        assertEquals(4 * MM, book.strictest(ConstraintKind.PHYSICAL_HOLE_CLEARANCE)?.second?.limits?.least)
    }

    @Test
    fun anAreaForInkCountsOnOtherLayersOnlyForInk() {
        val items = """
            (segment (start 0 0) (end 5 0) (width 0.2) (layer "F.Cu") (net "A"))
            (segment (start 0 1) (end 5 1) (width 0.2) (layer "F.Cu") (net "B"))
            (zone (layer "F.SilkS") (name "ink") (uuid "00000000-0000-4000-8000-00000000000a") (keepout (tracks allowed) (vias allowed)
              (pads allowed) (copperpour allowed) (footprints allowed)) (polygon (pts (xy -5 -5) (xy 9 -5) (xy 9 9) (xy -5 9))))"""
        val limits = "(constraint silk_clearance (min 1mm)) (constraint clearance (min 1mm))"
        val rules = "(version 1) (rule near $limits (condition \"A.insideArea('ink')\"))"
        val asked = Asked(facts(board(items)))
        val (a, b) = asked.items.filterIsInstance<TrackItem>()
        val expected = mapOf(ConstraintKind.SILK_CLEARANCE to "near", ConstraintKind.CLEARANCE to null)
        for (order in listOf(expected.keys.toList(), expected.keys.reversed())) {
            val judge = Judge(RuleBook(asked.facts, userRules = RuleFile.read(rules, asked.facts::layers).rules))
            for (kind in order) {
                assertEquals(expected[kind] != null, judge.verdict(kind, a, b, Layer.FRONT_COPPER).rule?.name == "near", "$kind of $order")
            }
        }
    }

    @Test
    fun buriedViasCanHaveASizeOfTheirOwn() {
        val buried = "(via buried (at 20 20) (size 0.45) (drill 0.2) (layers \"In1.Cu\" \"In2.Cu\") (net 1))"
        val through = "(via (at 30 20) (size 0.6) (drill 0.3) (layers \"F.Cu\" \"B.Cu\") (net 1))"

        fun wanted(group: NetClass): List<Int?> {
            val asked = Asked(facts(board("(net 1 \"A\") $buried $through"), NetClasses(group)))
            val judge = Judge(RuleBook(asked.facts))
            return asked.items.filterIsInstance<ViaItem>().flatMap { via ->
                listOf(ConstraintKind.VIA_DIAMETER, ConstraintKind.HOLE_SIZE).map { judge.verdict(it, via, null, Layer.IN_1).wanted }
            }
        }
        val group = NetClass("Default", viaDiameter = 600_000, viaDrill = 300_000)
        assertEquals(listOf(600_000, 300_000, 600_000, 300_000), wanted(group))
        val own = group.copy(buriedViaDiameter = 450_000, buriedViaDrill = 200_000)
        assertEquals(listOf(450_000, 200_000, 600_000, 300_000), wanted(own))
        assertEquals(listOf(200_000, 300_000), listOf(Via.Kind.BURIED, Via.Kind.BLIND).map(own::drill))
    }

    @Test
    fun ofClassesThatAskForTheSameOneIsNamedWhateverTheirOrder() {
        val classes = listOf("One", "Two").map { NetClass(it, clearance = 400_000) }
        val patterns = listOf(NetPattern("A", "One"), NetPattern("B", "Two"))
        val titles = listOf(classes, classes.reversed()).flatMap { order ->
            val asked =
                Asked(
                    facts(
                        board(ITEMS.replace("%PAD", "")),
                        NetClasses(
                            NetClass("Default"),
                            order.associateBy {
                                it.name
                            },
                            patterns = patterns,
                        ),
                    ),
                )
            val judge = Judge(RuleBook(asked.facts))
            val (a, b) = asked.items.filterIsInstance<TrackItem>()
            listOf(
                judge.verdict(ConstraintKind.CLEARANCE, a, b, Layer.FRONT_COPPER),
                judge.verdict(ConstraintKind.CLEARANCE, b, a, Layer.FRONT_COPPER),
            )
        }.map { it.title }
        assertEquals(1, titles.distinct().size, "$titles")
    }

    @Test
    fun aVerdictCanBeExplained() {
        with(Judged("""(version 1) (rule near (condition "A.NetName == 'A'") (constraint clearance (min 0.25mm)))""")) {
            val why = why(a, b)
            assertEquals(250_000, why.verdict.least)
            assertEquals("near", why.reasons.single { it.part == Reason.Part.COUNTS }.rule.name)
            val overruled = why.reasons.filter { it.part == Reason.Part.OVERRULED }
            assertEquals(listOf(400_000, 200_000), overruled.map { it.limits.least })
            assertTrue(why.reasons.any { it.part == Reason.Part.DOES_NOT_HOLD })
            assertEquals("netclass 'Wide'", why(b, positive).reasons.first { it.part == Reason.Part.COUNTS }.rule.title)
        }
        with(Judged(pad = "(clearance 0.7)")) {
            val why = why(pads[0], b)
            assertEquals("pad", why.verdict.title)
            assertTrue(why.reasons.none { it.part == Reason.Part.COUNTS })
        }
    }
}
