package dittotrace.board.project

import dittotrace.board.Footprint
import dittotrace.board.Via
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.expressions.Surroundings
import dittotrace.model.Severity
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

private fun open(name: String, vararg endings: String) = assertNotNull(
    openBoard("qa/data/pcbnew/$name.kicad_pcb", StillWorld) { path ->
        if (path.substringAfterLast('.') in
            endings
        ) {
            kicadFile(path)
        } else {
            null
        }
    },
)

private const val RULES = "(version 1)\n(rule good (constraint clearance (min 1mm)))\n(rule bad (constraint nothing))"

class BoardOpeningTest {
    @Test
    fun footprintsGetTheClassesTheProjectAssigns() {
        val opened = open("component_classes", "kicad_pcb", "kicad_pro")
        val classes = opened.board.all<Footprint>().associate { it.reference to opened.rules.facts.componentClasses(it) }
        val named = mapOf(
            "C1" to listOf("CAP_1", "CLASS_3", "CLASS_4"),
            "C2" to listOf("CAP_2", "CLASS_3"),
            "R8" to listOf("RES_1", "RES_2"),
            "R88" to listOf("RES_2"),
            "R2" to listOf("CLASS_1", "RES_1", "RES_2", "RES_3"),
            "R1" to listOf("CLASS_1", "CLASS_2", "RES_1", "RES_2", "RES_4"),
            "U1" to listOf("ANY"),
            "U2" to listOf("ANY"),
            "U3" to listOf("MULTI_REF"),
            "U4" to listOf("MULTI_REF"),
            "U55" to listOf("REF_WILDCARD", "REF_WILDCARD2"),
            "U555" to listOf("REF_WILDCARD2"),
        )
        for ((reference, expected) in named) assertEquals(expected, classes[reference], reference)
        assertTrue(classes.getValue("R3").containsAll(listOf("/SHEET1/", "RES_1", "RES_2")))
        assertTrue("CAP_1" !in classes["C3"].orEmpty() && "CAP_2" !in classes["C3"].orEmpty())
    }

    @Test
    fun aRuleOfTheUserWinsAndBringsItsSeverity() {
        val opened = open("severities", "kicad_pcb", "kicad_pro", "kicad_dru")
        assertTrue(opened.ruleFaults.isEmpty())
        val judge = Judge(opened.rules)
        val verdicts = buildList {
            opened.rules.facts.view.forEach { item -> add(judge.verdict(ConstraintKind.EDGE_CLEARANCE, item)) }
        }
        val byUser = verdicts.filter { it.rule?.name == "board_edge" }
        assertTrue(byUser.isNotEmpty() && byUser.all { it.least == 1_000_000 && it.severity == Severity.IGNORED })
        assertTrue(verdicts.any { it.rule?.isImplicit == true })
    }

    @Test
    fun aBoardWithoutAProjectGetsTheUsualRules() {
        val opened = open("severities", "kicad_pcb")
        assertEquals(BoardCheck.CLEARANCE.usual, opened.rules.settings.severity(BoardCheck.CLEARANCE))
        assertNull(openBoard("none.kicad_pcb", StillWorld) { null })
    }

    @Test
    fun aViaWithoutADrillTakesThatOfItsClass() {
        val board = "(kicad_pcb (version 20261217) (generator \"test\") (layers (0 \"F.Cu\" signal) (2 \"B.Cu\" signal)) " +
            "(via (at 0 0) (size 0.6) (layers \"F.Cu\" \"B.Cu\") (net \"A\")) " +
            "(via (at 5 0) (size 0.6) (drill 0.2) (layers \"F.Cu\" \"B.Cu\") (net \"A\")))"
        val project = """{"net_settings": {"classes": [{"name": "Default", "via_drill": 0.4}]}}"""
        val files = mapOf("a.kicad_pcb" to board, "a.kicad_pro" to project)
        val opened = assertNotNull(openBoard("a.kicad_pcb", StillWorld) { files[it]?.encodeToByteArray() })
        assertEquals(listOf(400_000, 200_000), opened.board.all<Via>().map { it.drill })
        assertEquals(opened.board, opened.rules.facts.board)
    }

    @Test
    fun aRuleFileWithAFaultCountsForNothing() {
        val opened = assertNotNull(
            openBoard("qa/data/pcbnew/severities.kicad_pcb", StillWorld) { path ->
                when (path.substringAfterLast('.')) {
                    "kicad_pcb" -> kicadFile(path)
                    "kicad_dru" -> RULES.encodeToByteArray()
                    else -> null
                }
            },
        )
        assertEquals(3, opened.ruleFaults.first().line)
        assertTrue(opened.rules.userRules.isEmpty())
    }
}
