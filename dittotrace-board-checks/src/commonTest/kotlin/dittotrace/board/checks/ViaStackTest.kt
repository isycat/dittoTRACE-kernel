package dittotrace.board.checks

import dittotrace.board.Board
import dittotrace.board.Generator
import dittotrace.board.StackLayer
import dittotrace.board.Stackup
import dittotrace.board.Via
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleBook
import dittotrace.model.Layer
import dittotrace.model.Severity
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** Microvias on top of each other, and what a drill can go through. */
class ViaStackTest {
    private fun kicad(name: String, limit: String = "", condition: String = ""): RuleBook =
        KicadCase("drc_via_stack/$name").let { it.book(it.board, "(version 1) " + limit(limit, condition)) }

    private fun limit(limit: String, condition: String = "", severity: String = "") = if (limit.isEmpty()) {
        ""
    } else {
        "(rule \"via stack limits\" " + (if (condition.isEmpty()) "" else "(condition \"$condition\") ") +
            (if (severity.isEmpty()) "" else "(severity $severity) ") + "(constraint $limit))"
    }

    private fun via(kind: String, from: String, to: String, x: Int = 10, drill: Double = 0.15) =
        "(via $kind (at $x 10) (size ${drill + 0.2}) (drill $drill) (layers \"$from\" \"$to\") (filling yes) (net \"\")) "

    private fun micro(from: String, to: String, x: Int = 10, drill: Double = 0.15) = via("micro", from, to, x, drill)

    private fun pad(x: Int, drill: String, kind: String = "thru_hole", layers: String = "\"*.Cu\" \"*.Mask\"") =
        "(footprint \"f\" (layer \"F.Cu\") (at $x 10) (pad \"1\" $kind oval (at 0 0) (size 0.6 0.6) (drill $drill) (layers $layers))) "

    /** A board of [copper] layers with [items] and the usual stack of layers, each of them changed by [change]. */
    private fun board(copper: Int, items: String, limit: String = "", change: (StackLayer) -> StackLayer = { it }): RuleBook {
        val book = book(items, rules = limit, copper = copper)
        val stack = book.board.stackup.let { it.copy(layers = it.layers.map(change)) }
        return book.after(book.board.copy(setup = book.board.setup.copy(stackup = stack)))
    }

    private fun StackLayer.thick(vararg thickness: Double) =
        copy(sheets = thickness.map { sheets.first().copy(thickness = (it * MM).toInt()) })

    private val StackLayer.isDielectric get() = kind == StackLayer.Kind.DIELECTRIC

    private fun builtUp(layer: StackLayer) = if (layer.isDielectric) layer.copy(typeName = "prepreg") else layer

    private fun uniform(layer: StackLayer) = when (layer.kind) {
        StackLayer.Kind.DIELECTRIC -> builtUp(layer).thick(0.1)
        StackLayer.Kind.COPPER -> layer.thick(0.035)
        else -> layer
    }

    private fun RuleBook.count(check: BoardCheck) = faults(check).size

    @Test
    fun aGoodStackHasNoFaults() {
        val items = micro("F.Cu", "In1.Cu") + micro("In1.Cu", "In2.Cu")
        val book = board(4, items, limit("hole_aspect_ratio (max 1.0)")) { if (it.isDielectric) builtUp(it).thick(0.1) else it }
        assertEquals(emptyList(), book.faults(*ALL).map { it.text })
    }

    @Test
    fun aStackThatDoesNotFillItsSpanOnceIsMalformed() {
        assertEquals(1, kicad("StackNotTilingItsSpanReported").count(BoardCheck.MALFORMED_MICROVIA_STACK_SPAN))
        val good = kicad("StackTooDeepReported")
        assertEquals(0, good.count(BoardCheck.MALFORMED_MICROVIA_STACK_SPAN))
        assertEquals(1, good.after(good.board.withFirstViaTwice()).count(BoardCheck.MALFORMED_MICROVIA_STACK_SPAN))
    }

    private fun Board.withFirstViaTwice(): Board {
        val double = all<Via>().first().copy(id = NEW)
        val handle = items.handles.first { items[it] is Generator }
        val stack = items[handle] as Generator
        return edited {
            add(double)
            set(handle, stack.copy(members = stack.members + NEW))
        }
    }

    @Test
    fun viasUnderOthersMustBeFilled() {
        val expected = mapOf(
            "UnfilledInnerHopReported" to 1,
            "LooseStackedMicroviasReportNotFilled" to 1,
            "GeneratorStackIsNotReportedTwice" to 2,
            "OverlappingButOffsetMicroviasAreOneStructure" to 1,
            "ClearOfTheViaBelowIsAStaggerNotAStack" to 0,
            "EveryHopOfAStackMustBeFilled" to 2,
            "ALoneMicroviaMayBeUnfilled" to 0,
            "ZeroSpanMicroviasDoNotMultiplyViolations" to 0,
            "FillFromBoardHonoursTheBoardDefault" to 0,
            "AViaCarriedTwiceIsReportedOnce" to 1,
            "TouchingHolesFormAColumn" to 1,
            "ASecondHopSharingALandingViaIsStillChecked" to 2,
        )
        assertEquals(expected, expected.mapValues { (name, _) -> kicad(name).count(BoardCheck.MICROVIA_STACK_NOT_FILLED) })
        assertEquals(0, kicad("UnfilledInnerHopReported").count(BoardCheck.MALFORMED_MICROVIA_STACK_SPAN))
    }

    @Test
    fun aStackMayBeAsDeepAsARuleSays() {
        fun depth(name: String, limit: Int, condition: String = "") =
            kicad(name, "microvia_stack_depth (max $limit)", condition).count(BoardCheck.MICROVIA_STACK_DEPTH)
        assertEquals(1, depth("StackTooDeepReported", 1))
        assertEquals(1, depth("LooseStackedMicroviasReportDepth", 2))
        assertEquals(0, depth("CoaxialButSeparatedMicroviasAreNotOneStack", 1))
        assertEquals(0, kicad("ClearOfTheViaBelowIsAStaggerNotAStack").count(BoardCheck.MICROVIA_STACK_DEPTH))
        assertEquals(1, depth("MicroviaStackDepthRuleIsHonoured", 2))
        assertEquals(0, depth("MicroviaStackDepthRuleIsHonoured", 4))
        assertEquals(1, depth("MicroviaStackDepthRuleIsHonoured", 2, "A.isStackedVia()"))
        val ignored = limit("microvia_stack_depth (max 1)", severity = "ignore")
        assertEquals(0, board(4, micro("F.Cu", "In1.Cu") + micro("In1.Cu", "In2.Cu"), ignored).count(BoardCheck.MICROVIA_STACK_DEPTH))
    }

    private fun aspects(copper: Int, items: String, limit: Double, condition: String = "", change: (StackLayer) -> StackLayer = { it }) =
        board(copper, items, limit("hole_aspect_ratio (max $limit)", condition), change).count(BoardCheck.HOLE_ASPECT_RATIO)

    @Test
    fun aMicroviaMayNotBeTooDeepForItsDrill() {
        val via = micro("F.Cu", "In1.Cu")
        assertEquals(1, aspects(6, via, 1.0))
        assertEquals(0, board(6, via).count(BoardCheck.HOLE_ASPECT_RATIO))
        assertEquals(1, book(via, rules = limit("hole_aspect_ratio (max 0.5)")).count(BoardCheck.HOLE_ASPECT_RATIO))
        val ignored =
            board(4, via, limit("hole_aspect_ratio (max 0.1)", severity = "ignore")) { if (it.isDielectric) it.thick(0.1) else it }
        assertEquals(0, ignored.count(BoardCheck.HOLE_ASPECT_RATIO))
        var isFirst = true
        val inTwoSheets = aspects(6, via, 1.2) { if (it.isDielectric && isFirst) it.thick(0.1, 0.1).also { isFirst = false } else it }
        assertEquals(1, inTwoSheets)
    }

    @Test
    fun aMicroviaFromTheBackGoesThroughTheFoilOfTheBack() {
        val found = aspects(6, micro("In4.Cu", "B.Cu", drill = 0.1), 1.25) {
            when {
                it.isDielectric -> if (it.dielectric == 5) it.thick(0.1) else it
                it.kind == StackLayer.Kind.COPPER -> it.thick(
                    if (it.layer == Layer.FRONT_COPPER ||
                        it.layer == Layer.BACK_COPPER
                    ) {
                        0.035
                    } else {
                        0.0175
                    },
                )
                else -> it
            }
        }
        assertEquals(1, found)
    }

    @Test
    fun anyPlatedHoleMayBeTooDeepForItsDrill() {
        val through = via("", "F.Cu", "B.Cu", drill = 0.05) + via("", "F.Cu", "B.Cu", 20, 0.1)
        assertEquals(1, aspects(4, through, 6.0, change = ::uniform))
        assertEquals(0, aspects(4, via("blind", "F.Cu", "In1.Cu", drill = 0.05), 6.0, change = ::uniform))
        assertEquals(1, aspects(4, pad(10, "oval 0.2 0.05") + pad(20, "0.1"), 6.0, change = ::uniform))
        val ofTwoKinds = micro("F.Cu", "In1.Cu", drill = 0.1) + via("", "F.Cu", "B.Cu", 20, 0.1)
        assertEquals(1, aspects(4, ofTwoKinds, 1.0, "A.Via_Type == 'Micro'", ::uniform))
        assertEquals(1, aspects(4, via("buried", "In1.Cu", "In2.Cu", drill = 0.05), 3.0, change = ::uniform))
        assertEquals(0, aspects(4, pad(10, "0.05", "np_thru_hole", "\"*.Cu\" \"*.Mask\""), 6.0, change = ::uniform))
    }

    @Test
    fun aMicroviaThroughACoreIsAFault() {
        val vias = micro("F.Cu", "In1.Cu") + micro("In1.Cu", "In2.Cu", 30)
        assertEquals(1, board(6, vias).count(BoardCheck.MICROVIA_CROSSES_CORE))
        val twice = micro("F.Cu", "In1.Cu") + micro("F.Cu", "In1.Cu", 30)
        val book = board(6, twice, limit("hole_aspect_ratio (max 0.1)")).with(mapOf(BoardCheck.HOLE_ASPECT_RATIO to Severity.IGNORED))
        assertEquals(2, book.report().of(BoardCheck.MICROVIA_CROSSES_CORE).size)
        assertEquals(0, book.report().of(BoardCheck.HOLE_ASPECT_RATIO).size)
    }

    @Test
    fun aMicroviaGoesThroughOneDielectric() {
        fun spans(items: String) = board(6, items, change = ::builtUp).faults(BoardCheck.MICROVIA_SPANS_DIELECTRICS)
        assertContains(spans(micro("F.Cu", "In2.Cu")).single().text, "2 dielectrics")
        assertContains(spans(micro("In1.Cu", "In3.Cu")).single().text, "2 dielectrics")
        assertEquals(0, spans(micro("F.Cu", "In1.Cu")).size)
        assertEquals(0, spans(micro("In1.Cu", "In2.Cu")).size)
        assertEquals(0, spans(via("buried", "In1.Cu", "In4.Cu", drill = 0.3)).size)
        assertContains(spans(micro("In1.Cu", "In4.Cu", drill = 0.3)).single().text, "3 dielectrics")
        val column = micro("F.Cu", "In1.Cu") + micro("In1.Cu", "In2.Cu") + micro("In2.Cu", "In3.Cu") + micro("In3.Cu", "In4.Cu")
        assertEquals(0, spans(column).size)
        assertEquals(0, board(6, micro("F.Cu", "In2.Cu"), change = ::builtUp).count(BoardCheck.MICROVIA_CROSSES_CORE))
        val throughCore = board(6, micro("F.Cu", "In2.Cu"))
        assertEquals(1, throughCore.count(BoardCheck.MICROVIA_CROSSES_CORE))
        assertEquals(1, throughCore.count(BoardCheck.MICROVIA_SPANS_DIELECTRICS))
    }

    private companion object {
        val NEW = Uuid.parse("12345678-1234-1234-1234-123456789abc")!!
        val ALL = arrayOf(
            BoardCheck.MALFORMED_MICROVIA_STACK_SPAN,
            BoardCheck.MICROVIA_STACK_NOT_FILLED,
            BoardCheck.MICROVIA_STACK_DEPTH,
            BoardCheck.HOLE_ASPECT_RATIO,
            BoardCheck.MICROVIA_CROSSES_CORE,
        )
    }
}
