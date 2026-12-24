package dittotrace.schematic.editing

import dittotrace.model.LibraryId
import dittotrace.schematic.UsedReferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UsedReferencesTest {
    private class Tracked(vararg used: String) {
        var used = UsedReferences.of(used.asList())

        /** The number that a new symbol gets, which is then used. */
        fun next(
            prefix: String,
            from: Int = 1,
            units: List<Int> = emptyList(),
            part: Part = part("LM358"),
            holders: Map<Int, List<Pair<Part, Int>>> = emptyMap(),
        ): Int {
            val inUse = NumbersInUse(used)
            for ((number, symbols) in holders) for ((other, unit) in symbols) inUse.add(prefix, number, other, unit)
            val number = inUse.firstFree(prefix, from, part, units.toSet())
            if (number !in holders) used += "$prefix$number"
            return number
        }
    }

    private data class Case(
        val name: String,
        val expected: Int,
        val units: List<Int>,
        val holders: Map<Int, List<Pair<Part, Int>>> = emptyMap(),
        val from: Int = 1,
        val used: List<String> = emptyList(),
    )

    @Test
    fun getNextRefDesForUnitsBasicCases() {
        val part = part("LM358")
        fun held(vararg units: Int, by: Part = part) = units.map { by to it }
        val cases = listOf(
            Case("nothing used, no units", 1, emptyList()),
            Case("nothing used", 1, listOf(1, 2)),
            Case("a unit is taken", 2, listOf(1, 2), mapOf(1 to held(1))),
            Case("other units are taken", 1, listOf(1, 2), mapOf(1 to held(3, 4))),
            Case("another value", 2, listOf(1), mapOf(1 to held(1, by = part("LM741")))),
            Case("used before", 2, listOf(1), used = listOf("U1")),
            Case("a start above what is free", 10, listOf(2), mapOf(5 to held(1)), from = 10),
            Case("gaps", 3, listOf(1, 3), mapOf(2 to held(1), 4 to held(2)), used = listOf("U1")),
            Case("one of the units is taken", 2, listOf(2, 3), mapOf(1 to held(1, 2))),
            Case("another value with a free unit", 2, listOf(2), mapOf(1 to held(1, by = part("2k")))),
            Case("another library symbol", 2, listOf(2), mapOf(1 to held(1, by = part("LM358", "OpAmp_Single")))),
            Case("all units free", 1, listOf(1, 2, 3, 4)),
            Case("a neighbour is taken", 1, listOf(1, 3), mapOf(1 to held(2))),
            Case("all units taken", 2, listOf(1, 2, 3, 4), mapOf(1 to held(1, 2, 3, 4))),
            Case("the other units are free", 1, listOf(2, 4), mapOf(1 to held(1, 3))),
        )
        for (case in cases) {
            val tracked = Tracked(*case.used.toTypedArray())
            assertEquals(case.expected, tracked.next("U", case.from, case.units, part, case.holders), case.name)
            assertEquals(case.expected !in case.holders, "U${case.expected}" in tracked.used, case.name)
        }
    }

    @Test
    fun getNextRefDesForUnitsEdgeCases() {
        val tracked = Tracked()
        assertEquals(1, tracked.next("R"))
        assertTrue("R1" in tracked.used)
        tracked.used += "R3"
        assertEquals(2, tracked.next("R"))
        assertEquals(1, tracked.next("C", units = listOf(1, 2)))
    }

    @Test
    fun getNextRefDesForUnitsUsagePattern() {
        val part = part("LM358")
        val holders = mapOf(1 to listOf(part to 1, part to 2), 3 to listOf(part to 1))
        val tracked = Tracked()
        assertEquals(2, tracked.next("U", units = listOf(1, 2), holders = holders))
        assertEquals(1, tracked.next("U", units = listOf(3, 4), holders = holders))
        val more = holders + (4 to listOf(part to 1))
        assertEquals(5, tracked.next("U", from = 4, units = listOf(1), part = part("LM741"), holders = more))
    }

    @Test
    fun numbersAreNotGivenAgain() {
        val tracked = Tracked("U1", "U3")
        assertFalse("U2" in tracked.used)
        assertEquals(2, tracked.next("U", units = listOf(1, 2)))
        assertEquals(5, tracked.next("U", from = 5, units = listOf(1, 2)))
        val read = Tracked()
        read.used = assertNotNull(UsedReferences.parse(tracked.used.toString()))
        assertTrue(listOf("U1", "U2", "U3", "U5").all { it in read.used })
        assertEquals(4, read.next("U", units = listOf(1, 2)))
        val held = mapOf(6 to listOf(part("LM358") to 1))
        assertEquals(7, read.next("U", units = listOf(1, 2), holders = held))
    }

    @Test
    fun serializationWithTrackedReferences() {
        val tracked = Tracked("R1", "R3")
        assertEquals(2, tracked.next("R"))
        assertEquals("R1-3", tracked.used.toString())
        assertEquals(4, tracked.next("R"))
    }

    @Test
    fun refDesTrackerStateConsistency() {
        val tracked = Tracked("R1", "R3", "R5")
        assertFalse("R2" in tracked.used || "R4" in tracked.used)
        assertEquals(listOf(2, 4, 6), List(3) { tracked.next("R") })
        assertEquals(6, tracked.used.size)
    }

    @Test
    fun cacheConsistencyAfterInserts() {
        val tracked = Tracked("C1", "C5", "C10")
        assertEquals(2, tracked.next("C"))
        tracked.used += "C3"
        assertEquals(4, tracked.next("C"))
        assertEquals(7, tracked.next("C", from = 7))
        assertEquals("C1-5,C7,C10", tracked.used.toString())
    }

    @Test
    fun refDesTrackerIntegration() {
        val tracked = Tracked("U1", "U3", "R1", "R2", "R5")
        assertEquals(2, tracked.next("U"))
        assertEquals(3, tracked.next("R"))
        assertEquals(1, tracked.next("IC"))
        assertEquals(5, tracked.next("U", from = 5))
        assertTrue(listOf("U2", "R3", "IC1", "U5").all { it in tracked.used })
    }

    @Test
    fun serializationWithComplexRefs() {
        val tracked = Tracked("U1", "U3", "IC1", "IC5")
        assertEquals(2, tracked.next("U"))
        assertEquals(3, tracked.next("IC", from = 3))
        val read = Tracked()
        read.used = assertNotNull(UsedReferences.parse(tracked.used.toString()))
        assertEquals(tracked.used, read.used)
        assertEquals(4, read.next("U"))
        assertEquals(2, read.next("IC"))
    }

    @Test
    fun insertPowerFlagRefDes() {
        val one = UsedReferences.of(listOf("#PWR304"))
        assertTrue("#PWR304" in one)
        assertEquals(one, one + "#PWR304")
        assertTrue("#PWR305" in one + "#PWR305")
    }

    @Test
    fun serializationIsSortedAndStable() {
        val used = UsedReferences.of(listOf("R2", "C3", "#PWR1", "C1", "TP", "C2"))
        assertEquals("#PWR1,C1-3,R2,TP", used.toString())
        assertEquals(used, UsedReferences.parse("TP,C1-3,#PWR1,R2"))
    }

    @Test
    fun whatIsWrittenIsReadAgain() {
        val lists = listOf(
            listOf("C254", "C257", "C258", "#PWR304"),
            listOf("#FLG1"),
            listOf("U1U2", "U1U3"),
            listOf("304"),
            listOf("A-1", "A\\2", "B,3", "R-"),
        )
        for (references in lists) {
            val used = UsedReferences.of(references)
            val read = assertNotNull(UsedReferences.parse(used.toString()), used.toString())
            assertEquals(used, read)
            assertEquals(references.size.toLong(), read.size)
            assertTrue(references.all { it in read })
        }
        val old = assertNotNull(UsedReferences.parse("C254,C257-258,#PWR304"))
        assertTrue(listOf("C254", "C257", "C258", "#PWR304").all { it in old })
    }

    @Test
    fun overflowNumberFailsCleanly() = assertNull(UsedReferences.parse("R99999999999999999999"))
}

private fun part(value: String, symbol: String = "OpAmp_Dual") = Part(LibraryId("", symbol), value)
