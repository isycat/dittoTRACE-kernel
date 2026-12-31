package dittotrace.board.checks

import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.Track
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.find
import dittotrace.board.moved
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.widest
import dittotrace.files.with
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Severity
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Boards that KiCad once found too little or too much on. */
class KnownBoardsTest {
    private val unasked = listOf(
        BoardCheck.COPPER_SLIVER,
        BoardCheck.NOT_IN_LIBRARY,
        BoardCheck.DIFFERS_FROM_LIBRARY,
        BoardCheck.TRACK_OFF_VIA_CENTER,
    )

    private fun RuleBook.without(checks: List<BoardCheck>): RuleBook = with(checks.associateWith { Severity.IGNORED })

    private fun errors(book: RuleBook): Int = book.report().violations.count { it.severity == Severity.ERROR }

    @Test
    fun boardsWithoutFaultsHaveNone() {
        val boards = "issue4139 issue4774 issue5978 issue5990 issue6443 issue7567 issue7975 issue8407 issue10906 issue12609 issue14412 " +
            "issue15280 issue14008 issue17967/issue17967 issue18203 issue18839 issue26293 unconnected-netnames/unconnected-netnames " +
            "net_tie_drc net_tie_hole_clearance issue24974 diff_pair_uncoupled_tuning_drc"
        val more = listOf(BoardCheck.INVALID_OUTLINE, BoardCheck.UNCONNECTED, BoardCheck.STARVED_THERMAL)
        val found = boards.split(' ').associateWith { errors(kicadBook(it).without(unasked + more)) }
        assertEquals(emptyMap(), found.filterValues { it > 0 })
    }

    /** The counts are KiCad's but for issue7267, where it reports each side of one item that is too near to the edge. */
    @Test
    fun boardsWithFaultsHaveAllOfThem() {
        val boards = "issue1358 2,issue2512 5,issue2528 1,issue5750 4,issue5854 3,issue6879 6,issue6945 2,issue7241 1,issue7267 5," +
            "issue7325 2,issue8003 2,issue9081 2,issue12109 8,issue14334 2,issue16566 6,issue18142 1,reverse_via 3,intersectingzones 1," +
            "fill_bad 1,issue18878 12,issue19325/issue19325 4,issue22102 2,issue11814 2"
        val expected = boards.split(',').associate { it.substringBefore(' ') to it.substringAfter(' ').toInt() }
        val more = mapOf(
            "issue19325/issue19325" to listOf(BoardCheck.HOLE_TO_HOLE),
            "issue22102" to listOf(BoardCheck.UNCONNECTED, BoardCheck.DANGLING_TRACK),
            "issue18142" to listOf(BoardCheck.MICROVIA_CROSSES_CORE, BoardCheck.MICROVIA_SPANS_DIELECTRICS),
        )
        val found = expected.mapValues { (board, _) ->
            kicadBook(board).without(unasked + more[board].orEmpty()).report().violations.count { !it.isExcluded }
        }
        assertEquals(expected, found)
    }

    @Test
    fun filledZonesOfGoodBoardsHaveNoFaults() {
        for (board in listOf("issue19090/issue19090", "issue23467/issue23467")) {
            val book = kicadBook(board).filled().without(unasked + BoardCheck.INVALID_OUTLINE + BoardCheck.UNCONNECTED)
            assertEquals(0, errors(book.with(mapOf(BoardCheck.STARVED_THERMAL to Severity.ERROR))), board)
        }
    }

    @Test
    fun aTextThatTeardropsRunIntoIsOneShort() {
        val shorts = kicadBook("issue24649").filled().faults(BoardCheck.SHORT)
        assertEquals(1, shorts.count { short -> short.items.any { it.part == ItemKey.Part.FIELD } })
    }

    @Test
    fun holesThatAreTooCloseNameTheDistanceThatTheRuleAsksFor() {
        val book = kicadBook("issue22267")
        val faults = book.faults(BoardCheck.HOLE_TO_HOLE)
        assertTrue(faults.isNotEmpty())
        val least = book.settings.least.holeToHole
        assertTrue(faults.all { measure(least) in it.text }, faults.first().text)
    }

    @Test
    fun aPadAndAViaAreReportedOnce() {
        val report = kicadBook("padvia").report()
        assertEquals(1, report.of(BoardCheck.CLEARANCE).size)
        assertEquals(2, report.of(BoardCheck.HOLE_CLEARANCE).size)
        assertEquals(0, report.of(BoardCheck.EDGE_CLEARANCE).size)
    }

    @Test
    fun aFillInsideTheFillOfAnotherNetIsTooClose() {
        val case = KicadCase("issue16182")
        val board = case.board
        val power = board.items.handles.first { (board.items[it] as? Zone)?.net == board.nets.find("+3V3") }
        val ground = board.items.handles.first { (board.items[it] as? Zone)?.name == "outer_pour" }
        val way = Point(6_940_000, 24_450_000)
        val moved = board.edited { set(power, board.items[power].moved(way)) }
        val faults = case.book(moved).faults(BoardCheck.CLEARANCE, BoardCheck.SHORT)
        assertTrue(faults.any { fault -> fault.items.map { it.handle }.toSet() == setOf(power, ground) })
    }

    @Test
    fun aValueOfAFootprintCanBeAskedFor() {
        val case = KicadCase("issue26076/issue26076")
        for (condition in listOf("A.Value == '2.0k'", "A.Datasheet == '*vishay*'")) {
            val rules = "(version 1) (rule r (condition \"A.Type == 'Pad' && $condition\") (constraint assertion \"A.Type == 'Via'\"))"
            val pads = case.book(rules = rules).faults(BoardCheck.ASSERTION_FAILURE).map { it.items[0] }
            assertEquals(4, pads.distinct().size, condition)
        }
    }

    @Test
    fun rulesForClassesOfNetsAndOfFootprintsBothApply() {
        val rules = kicadBook("issue24211/issue24211").faults(BoardCheck.CLEARANCE).mapNotNull { it.rule?.name }
        assertContains(rules, "pcblint_buck_feedback_away_from_switch_node")
        assertContains(rules, "pcblint_inductor_sensitive_trace_keepout_no_track")
    }

    @Test
    fun footprintsAndProjectsGiveComponentClasses() {
        assertEquals(2, kicadBook("component_classes_drc").filled().faults(BoardCheck.ASSERTION_FAILURE).size)
    }

    @Test
    fun aRuleCanAskHowAnItemIsTurned() {
        assertEquals(1, kicadBook("orientation_drc").filled().faults(BoardCheck.ASSERTION_FAILURE).size)
    }

    @Test
    fun aRuleThatAcceptsAFaultMarksIt() {
        val faults = kicadBook("issue24264/issue24264").report().of(BoardCheck.COURTYARDS_OVERLAP)
        assertTrue(faults.isNotEmpty())
        assertTrue(faults.all { it.severity == Severity.EXCLUDED })
    }

    @Test
    fun aRuleForOneSideOfABoardLeavesTheOtherAlone() {
        val rules = "(version 1) (rule front (layer F.Cu) (condition \"A.Type == 'Track'\") (constraint assertion \"A.Width > 100mm\"))"
        val book = KicadCase("issue17967/issue17967").book(rules = rules)
        val faults = book.faults(BoardCheck.ASSERTION_FAILURE)
        assertEquals(setOf(Layer.FRONT_COPPER), faults.map { it.layer }.toSet())
        assertEquals(
            book.board.all<TrackSegment>().count {
                it.layer == Layer.FRONT_COPPER
            },
            faults.count { book.board.items[it.items[0].handle] is TrackSegment },
        )
    }

    @Test
    fun anAssertionIsCheckedOnTheLayerOfItsRule() {
        val rules = "(version 1) (rule back (layer B.Cu) (condition \"A.Type == 'Via' && L == 'B.Cu'\") " +
            "(constraint assertion \"L == 'F.Cu'\"))"
        val book = KicadCase("issue17967/issue17967").book(rules = rules)
        val faults = book.faults(BoardCheck.ASSERTION_FAILURE)
        assertEquals(book.board.all<Via>().size, faults.size)
        assertTrue(faults.all { it.layer == Layer.BACK_COPPER })
    }

    @Test
    fun aRuleOfAViaKnowsTheLayerItIsAskedFor() {
        val book = kicadBook("courtyard_via_layers/courtyard_via_layers")
        val ground = book.item("3dabf713-a4fc-42a1-a89e-031a79420612")
        val signal = book.item("2cba258f-5364-4baa-aec7-aa46feab491d")
        val judge = Judge(book)
        judge.verdict(ConstraintKind.CLEARANCE, ground, signal, Layer.inner(2))
        assertEquals(MM / 10, judge.verdict(ConstraintKind.CLEARANCE, ground, signal, Layer.FRONT_COPPER).least)
    }

    @Test
    fun aViaIsInAnAreaOnlyOnTheLayersOfTheArea() {
        fun enclosed(layer: String): Int {
            val rules = "(version 1) (rule r (layer $layer) (condition \"A.Type == 'Via' && A.enclosedByArea('Test1')\") " +
                "(constraint assertion \"A.Type == 'Pad'\"))"
            return KicadCase("issue21184/issue21184").book(rules = rules).faults(BoardCheck.ASSERTION_FAILURE).size
        }
        assertEquals(4, enclosed("F.Cu"))
        assertEquals(0, enclosed("B.Cu"))
    }

    @Test
    fun rulesWithConditionsDoNotSetAPhysicalClearanceForAll() {
        assertEquals(0, kicadBook("issue4139").widest(ConstraintKind.PHYSICAL_CLEARANCE))
    }

    @Test
    fun aNetClassNameWithABackslashIsOnlyAName() {
        val case = KicadCase("connection_width_rules")
        val book = case.book()
        val renamed = "High_current\\"
        val classes = book.facts.netClasses.let { all ->
            all.copy(
                classes = all.classes.mapValues { (key, value) ->
                    if (key ==
                        "High_current"
                    ) {
                        value.copy(name = renamed)
                    } else {
                        value
                    }
                }.mapKeys { it.value.name },
            )
        }
        val facts = BoardFacts(book.facts.view, classes)
        val changed = RuleBook(facts, book.settings, book.userRules)
        val warnings = changed.report().of(BoardCheck.GENERIC_WARNING)
        assertEquals(1, warnings.size)
        assertContains(warnings[0].text, "'$renamed'")
        val (a, b) = listOf("net_1", "net_3").map { changed.board.nets.find(it) }.map { net ->
            changed.facts.view[ItemKey(changed.board.items.handles.last { (changed.board.items[it] as? Track)?.net == net })]!!
        }
        assertContains(Judge(changed).verdict(ConstraintKind.CLEARANCE, a, b, Layer.FRONT_COPPER).title, "'Default'")
    }

    @Test
    fun aRuleCanSayHowSevereAFaultIs() =
        assertEquals(8, kicadBook("severities").filled().report().violations.count { !it.isExcluded && it.severity != Severity.IGNORED })

    @Test
    fun viasCanBeForbiddenInPadsOnTheSurface() {
        fun pad(kind: String, x: Int, layers: String, drill: String = "") =
            "(footprint \"f\" (layer \"F.Cu\") (at $x 0) (pad \"1\" $kind (at 0 0) (size 2 2) $drill(layers $layers))) "
        fun via(x: Int) = "(via (at $x 0) (size 0.6) (drill 0.3) (layers \"F.Cu\" \"B.Cu\") (net \"\")) "
        val items =
            pad("smd rect", 0, "\"F.Cu\" \"F.Mask\"") + pad("thru_hole circle", 5, "\"*.Cu\" \"*.Mask\"", "(drill 0.8) ") + via(0) + via(5)
        val rule = "(rule under (condition \"A.Type == 'Via' && B.Pad_Type == 'SMD'\") (constraint physical_hole_clearance (min 0.01mm)))"
        val book = book(items, rules = rule)
        val fault = book.report().violations.single { it.rule?.name == "under" }
        assertEquals(0, assertNotNull(book.facts.view[fault.items.first()]).box.center.x)
    }
}
